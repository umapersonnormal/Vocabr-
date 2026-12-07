import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Builds an Android App Bundle (.aab, the format Google Play requires) without aapt2/bundletool:
 * the same manifest and resources as the APK, encoded as the protobuf messages that aapt2 writes for bundles
 * (frameworks/base/tools/aapt2/Resources.proto) and bundletool's BundleConfig (bundletool src/main/proto/config.proto).
 *
 * Layout: BundleConfig.pb, base/manifest/AndroidManifest.xml, base/resources.pb, base/res/..., base/dex/classesN.dex,
 * base/root/<java resources>. Signed afterwards with jarsigner (Play App Signing re-signs the generated APKs).
 */
object AabPackager {
    /** bundletool version recorded in BundleConfig.pb (the format revision this layout follows). */
    const val BUNDLETOOL_VERSION = "1.18.3"

    fun build(input: ApkPackager.Input, out: File) {
        val attr = ApkPackager.attrIds(input)
        val res = ApkPackager.resources(input)
        val (_, resIds) = ArscWriter.write(input.packageName, res)  // same ids as the APK
        val manifest = ApkPackager.manifest(input, resIds)
        out.parentFile.mkdirs(); out.delete()
        ZipOutputStream(out.outputStream().buffered()).use { zo ->
            fun put(name: String, data: ByteArray) { zo.putNextEntry(ZipEntry(name)); zo.write(data); zo.closeEntry() }
            put("BundleConfig.pb", bundleConfig())
            put("base/manifest/AndroidManifest.xml", ProtoXml.encode(manifest, attr))
            put("base/resources.pb", resourceTable(input.packageName, res, resIds))
            for ((path, data) in ApkPackager.resFiles(input, resIds, attr, proto = true)) put("base/$path", data)
            input.dexDir.listFiles { f -> f.name.endsWith(".dex") }!!.sortedBy { it.name }.forEach { put("base/dex/" + it.name, it.readBytes()) }
            ApkPackager.javaResources(input) { name, data -> put("base/root/$name", data) }
        }
    }

    /** Signs the bundle with the upload key (JAR signature, as Google Play expects) and verifies it. */
    fun sign(aab: File, ks: File, password: String, alias: String) {
        fun run(vararg cmd: String): String {
            val pb = ProcessBuilder(*cmd).redirectErrorStream(true)
            pb.environment()["VOKANTA_KS_PW"] = password
            val p = pb.start()
            val text = p.inputStream.bufferedReader().readText()
            if (p.waitFor() != 0) throw RuntimeException("${cmd[0]} falhou:\n$text")
            return text
        }
        run("jarsigner", "-keystore", ks.path, "-storetype", "PKCS12", "-storepass:env", "VOKANTA_KS_PW",
            "-sigalg", "SHA256withRSA", "-digestalg", "SHA-256", aab.path, alias)
        val v = run("jarsigner", "-verify", aab.path)
        if (!v.contains("jar verified")) throw RuntimeException("verificação do AAB falhou:\n$v")
        println("AAB assinado com a chave de upload e verificado: $aab")
    }

    // BundleConfig { Bundletool bundletool = 1 { string version = 2 } }
    fun bundleConfig(): ByteArray = ProtoWriter.of { message(1) { string(2, BUNDLETOOL_VERSION) } }

    /**
     * ResourceTable { Package package = 2 { PackageId package_id = 1 { id = 1 }, package_name = 2, Type type = 3 {
     *   TypeId type_id = 1, name = 2, Entry entry = 3 { EntryId entry_id = 1, name = 2, Visibility visibility = 3 { level = 1 },
     *   ConfigValue config_value = 6 { Configuration config = 1 (default), Value value = 2 { Item item = 4 { ... } } } } } } }
     */
    fun resourceTable(packageName: String, res: List<ArscWriter.Res>, ids: Map<String, Int>): ByteArray = ProtoWriter.of {
        message(2) {
            message(1) { uint(1, 0x7f) }
            string(2, packageName)
            for ((type, entries) in res.groupBy { it.type }) {
                val typeId = (ids["$type/${entries[0].name}"]!! shr 16) and 0xff
                message(3) {
                    message(1) { uint(1, typeId) }
                    string(2, type)
                    for (e in entries.sortedBy { ids["$type/${it.name}"]!! and 0xffff }) {
                        message(3) {
                            message(1) { uint(1, ids["$type/${e.name}"]!! and 0xffff) }
                            string(2, e.name)
                            message(3) { int(1, 1) } // Visibility.Level.PRIVATE (not public API of a library)
                            message(6) {
                                message(1) { }
                                message(2) {
                                    message(4) {
                                        if (e.value.startsWith("res/")) message(5) { string(1, e.value); int(2, if (e.value.endsWith(".xml")) 3 else 1) } // FileReference PROTO_XML / PNG
                                        else message(2) { string(1, e.value) } // String
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Encodes an [AxmlElement] tree as aapt2's protobuf XML (XmlNode), as found in an App Bundle's manifest. */
object ProtoXml {
    fun encode(root: AxmlElement, attrIds: (String) -> Int): ByteArray = ProtoWriter.of { element(this, root, attrIds, true) }

    // XmlNode { XmlElement element = 1 } ; XmlElement { namespace_declaration = 1, namespace_uri = 2, name = 3, attribute = 4, child = 5 }
    private fun element(w: ProtoWriter, e: AxmlElement, attrIds: (String) -> Int, root: Boolean) {
        w.message(1) {
            if (root) message(1) { string(1, "android"); string(2, AndroidBinaryXml.ANDROID_NS) }
            string(3, e.name)
            for (a in e.attrs) message(4) { attribute(this, a, attrIds) }
            for (c in e.children) message(5) { element(this, c, attrIds, false) }
        }
    }

    // XmlAttribute { namespace_uri = 1, name = 2, value = 3, resource_id = 5, Item compiled_item = 6 }
    // Item { Reference ref = 1 { id = 2 }, Primitive prim = 7 { int_decimal_value = 6, int_hexadecimal_value = 7, boolean_value = 8 } }
    private fun attribute(w: ProtoWriter, a: AxmlElement.Attr, attrIds: (String) -> Int) = with(w) {
        if (a.androidNs) string(1, AndroidBinaryXml.ANDROID_NS)
        string(2, a.name)
        when (a.type) {
            AxmlElement.TYPE_STRING -> string(3, a.raw!!)
            AxmlElement.TYPE_INT_DEC -> { string(3, a.data.toString()) }
            AxmlElement.TYPE_INT_HEX -> { string(3, "0x" + Integer.toHexString(a.data)) }
            AxmlElement.TYPE_INT_BOOLEAN -> { string(3, if (a.data != 0) "true" else "false") }
            AxmlElement.TYPE_REFERENCE -> { string(3, a.text ?: ("@0x" + Integer.toHexString(a.data))) }
            else -> error("tipo de atributo ${a.type}")
        }
        if (a.androidNs) uint(5, attrIds(a.name))
        when (a.type) {
            AxmlElement.TYPE_INT_DEC -> message(6) { message(7) { int(6, a.data) } }
            AxmlElement.TYPE_INT_HEX -> message(6) { message(7) { uint(7, a.data) } }
            AxmlElement.TYPE_INT_BOOLEAN -> message(6) { message(7) { bool(8, a.data != 0) } }
            AxmlElement.TYPE_REFERENCE -> message(6) { message(1) { uint(2, a.data) } }
            else -> {}
        }
    }
}
