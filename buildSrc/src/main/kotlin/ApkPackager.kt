import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import java.io.File
import java.net.URLClassLoader
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Builds an APK without aapt2: binary manifest + resources.arsc + dex + Java resources, then signs it (v1 + v2). */
object ApkPackager {
    class Input(
        val androidJar: File,
        val packageName: String,
        val versionCode: Int,
        val versionName: String,
        val minSdk: Int,
        val targetSdk: Int,
        val dexDir: File,
        /** Folder with ic_launcher_foreground.png and ic_launcher_background.png (adaptive icon layers, 108 dp = 432 px). */
        val resDir: File,
        val appLabel: String,
        val javaResourceJars: List<File>,
        val mainActivity: String,
    )

    private fun androidIds(androidJar: File, cls: String): (String) -> Int {
        val loader = URLClassLoader(arrayOf(androidJar.toURI().toURL()), null)
        val c = Class.forName("android.R$$cls", false, loader)
        return { name -> c.getField(name).getInt(null) }
    }

    fun attrIds(input: Input) = androidIds(input.androidJar, "attr")

    /** The app's resources (shared by the APK resources.arsc and the App Bundle resources.pb). */
    fun resources(input: Input) = listOf(
        ArscWriter.Res("drawable", "ic_launcher", "res/drawable/ic_launcher.xml"),
        ArscWriter.Res("drawable", "ic_launcher_background", "res/drawable/ic_launcher_background.png"),
        ArscWriter.Res("drawable", "ic_launcher_foreground", "res/drawable/ic_launcher_foreground.png"),
        ArscWriter.Res("string", "app_name", input.appLabel),
    )

    /**
     * Adaptive launcher icon (API 26+, the app's minSdk): full-bleed background + foreground layers, so launchers
     * mask it to their own shape instead of shrinking a legacy icon onto a white plate. The foreground alpha is also
     * the monochrome layer for themed icons (Android 13+).
     */
    fun adaptiveIcon(resIds: Map<String, Int>) = AxmlElement("adaptive-icon").apply {
        child("background") { ref("drawable", resIds["drawable/ic_launcher_background"]!!, "@drawable/ic_launcher_background") }
        child("foreground") { ref("drawable", resIds["drawable/ic_launcher_foreground"]!!, "@drawable/ic_launcher_foreground") }
        child("monochrome") { ref("drawable", resIds["drawable/ic_launcher_foreground"]!!, "@drawable/ic_launcher_foreground") }
    }

    /** Files of the res/ folder: path -> bytes for the APK (binary XML) or the bundle (proto XML). */
    fun resFiles(input: Input, resIds: Map<String, Int>, attr: (String) -> Int, proto: Boolean): Map<String, ByteArray> = linkedMapOf(
        "res/drawable/ic_launcher.xml" to (if (proto) ProtoXml.encode(adaptiveIcon(resIds), attr) else AndroidBinaryXml.encode(adaptiveIcon(resIds), attr)),
        "res/drawable/ic_launcher_background.png" to File(input.resDir, "ic_launcher_background.png").readBytes(),
        "res/drawable/ic_launcher_foreground.png" to File(input.resDir, "ic_launcher_foreground.png").readBytes(),
    )

    /** The manifest (single definition, encoded as binary XML for the APK and as protobuf XML for the App Bundle). */
    fun manifest(input: Input, resIds: Map<String, Int>): AxmlElement {
        val style = androidIds(input.androidJar, "style")
        return AxmlElement("manifest").apply {
            str("package", input.packageName, android = false)
            int("versionCode", input.versionCode)
            str("versionName", input.versionName)
            child("uses-sdk") { int("minSdkVersion", input.minSdk); int("targetSdkVersion", input.targetSdk) }
            child("application") {
                ref("label", resIds["string/app_name"]!!, "@string/app_name")
                ref("icon", resIds["drawable/ic_launcher"]!!, "@drawable/ic_launcher")
                ref("theme", style("Theme_Material_NoActionBar"), "@android:style/Theme.Material.NoActionBar")
                bool("hardwareAccelerated", true)
                bool("largeHeap", true)
                bool("allowBackup", false)
                bool("supportsRtl", true)
                // back navigation through OnBackInvokedCallback (predictive back, required behaviour when targeting API 36)
                bool("enableOnBackInvokedCallback", true)
                child("activity") {
                    str("name", input.mainActivity)
                    bool("exported", true)
                    hex("configChanges", 0x0080 or 0x0400 or 0x0100 or 0x0020 or 0x0800 or 0x0200 or 0x0010)
                    hex("windowSoftInputMode", 0x10)
                    hex("launchMode", 1)
                    child("intent-filter") {
                        child("action") { str("name", "android.intent.action.MAIN") }
                        child("category") { str("name", "android.intent.category.LAUNCHER") }
                    }
                }
            }
        }
    }

    fun buildUnsigned(input: Input, out: File) {
        val attr = attrIds(input)
        val (arsc, resIds) = ArscWriter.write(input.packageName, resources(input))
        val manifest = manifest(input, resIds)
        val axml = AndroidBinaryXml.encode(manifest, attr)
        out.parentFile.mkdirs()
        val counter = CountingStream(out.outputStream().buffered())
        ZipOutputStream(counter).use { zo ->
            fun deflated(name: String, data: ByteArray) { zo.putNextEntry(ZipEntry(name)); zo.write(data); zo.closeEntry() }
            fun stored(name: String, data: ByteArray, align: Int = 4) {
                val e = ZipEntry(name); e.method = ZipEntry.STORED; e.size = data.size.toLong(); e.compressedSize = data.size.toLong()
                e.crc = CRC32().also { it.update(data) }.value
                zo.flush()
                val nameLen = name.toByteArray(Charsets.UTF_8).size
                val base = counter.count + 30 + nameLen + 6
                val pad = ((align - (base % align)) % align).toInt()
                val extra = ByteArray(6 + pad)
                extra[0] = 0x35; extra[1] = 0xD9.toByte(); extra[2] = (2 + pad).toByte(); extra[3] = 0
                extra[4] = align.toByte(); extra[5] = 0
                e.extra = extra
                zo.putNextEntry(e); zo.write(data); zo.closeEntry()
            }
            deflated("AndroidManifest.xml", axml)
            stored("resources.arsc", arsc)
            for ((path, data) in resFiles(input, resIds, attr, proto = false)) if (path.endsWith(".png")) stored(path, data) else deflated(path, data)
            input.dexDir.listFiles { f -> f.name.endsWith(".dex") }!!.sortedBy { it.name }.forEach { deflated(it.name, it.readBytes()) }
            javaResources(input) { name, data -> deflated(name, data) }
        }
    }

    /** Non-class files of the app and library jars (i18n tables, dictionaries, G2P models...), first occurrence wins. */
    fun javaResources(input: Input, sink: (String, ByteArray) -> Unit) {
        val seen = HashSet<String>()
        for (jar in input.javaResourceJars) {
            ZipFile(jar).use { z ->
                for (e in z.entries()) {
                    if (e.isDirectory || e.name.endsWith(".class") || e.name.startsWith("META-INF/")) continue
                    if (e.name.endsWith(".kotlin_builtins") || e.name == "module-info.class") continue
                    if (!seen.add(e.name)) continue
                    sink(e.name, z.getInputStream(e).readBytes())
                }
            }
        }
    }

    class CountingStream(private val out: java.io.OutputStream) : java.io.OutputStream() {
        var count = 0L
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        override fun flush() = out.flush()
        override fun close() = out.close()
    }

    fun ensureKeystore(ks: File, password: String, alias: String = "vokanta", cn: String = "Vokanta") {
        if (ks.isFile) return
        ks.parentFile.mkdirs()
        val pb = ProcessBuilder("keytool", "-genkeypair", "-keystore", ks.path, "-storetype", "PKCS12", "-storepass:env", "VOKANTA_KS_PW",
            "-keypass:env", "VOKANTA_KS_PW", "-alias", alias, "-keyalg", "RSA", "-keysize", "4096", "-validity", "10000",
            "-dname", "CN=$cn, O=Vokanta, C=BR").inheritIO()
        pb.environment()["VOKANTA_KS_PW"] = password
        val p = pb.start()
        if (p.waitFor() != 0) throw RuntimeException("keytool falhou")
    }

    fun sign(unsigned: File, signed: File, ks: File, password: String, minSdk: Int) {
        val store = KeyStore.getInstance("PKCS12")
        ks.inputStream().use { store.load(it, password.toCharArray()) }
        val key = store.getKey("vokanta", password.toCharArray()) as PrivateKey
        val cert = store.getCertificate("vokanta") as X509Certificate
        val cfg = ApkSigner.SignerConfig.Builder("vokanta", key, listOf(cert)).build()
        signed.delete()
        ApkSigner.Builder(listOf(cfg)).setInputApk(unsigned).setOutputApk(signed).setMinSdkVersion(minSdk)
            .setV1SigningEnabled(false).setV2SigningEnabled(true).build().sign()
        val result = ApkVerifier.Builder(signed).setMinCheckedPlatformVersion(minSdk).build().verify()
        if (!result.isVerified) throw RuntimeException("Verificação da assinatura falhou: ${result.errors}")
        println("APK assinado e verificado (v1=${result.isVerifiedUsingV1Scheme}, v2=${result.isVerifiedUsingV2Scheme}): $signed")
    }
}
