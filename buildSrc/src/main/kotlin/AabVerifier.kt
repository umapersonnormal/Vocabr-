import com.squareup.wire.schema.Location
import com.squareup.wire.schema.Schema
import com.squareup.wire.schema.SchemaLoader
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.zip.ZipFile

/**
 * Checks an App Bundle written by [AabPackager] against the official .proto schemas (aapt2 Resources.proto,
 * bundletool config.proto): every protobuf file must decode without unknown fields and say exactly what the
 * APK says (same manifest elements, attributes, attribute resource ids and values; same resources), plus the
 * bundle layout rules of bundletool (module directories, dex names, referenced files present).
 */
object AabVerifier {
    private val schema: Schema by lazy {
        val dir = kotlin.io.path.createTempDirectory("vokanta-proto").toFile()
        for (p in listOf("frameworks/base/tools/aapt2/Resources.proto", "frameworks/base/tools/aapt2/Configuration.proto", "bundletool/config.proto")) {
            val f = File(dir, p); f.parentFile.mkdirs()
            AabVerifier::class.java.getResourceAsStream("/proto/$p")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        }
        val loader = SchemaLoader(FileSystem.SYSTEM)
        loader.initRoots(listOf(Location.get(dir.toOkioPath().toString())), emptyList())
        loader.loadSchema()
    }

    @Suppress("UNCHECKED_CAST")
    fun decode(type: String, bytes: ByteArray): Map<String, Any?> {
        val v = schema.protoAdapter(type, true).decode(bytes) as Map<String, Any?>
        fun noUnknown(x: Any?, path: String) {
            when (x) {
                is Map<*, *> -> for ((k, c) in x) {
                    check(k is String && k.toIntOrNull() == null) { "campo desconhecido $k em $path ($type)" }
                    noUnknown(c, "$path.$k")
                }
                is List<*> -> x.forEach { noUnknown(it, path) }
            }
        }
        noUnknown(v, type)
        return v
    }

    @Suppress("UNCHECKED_CAST")
    private fun Any?.m() = (this as? Map<String, Any?>) ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    private fun Any?.l() = (this as? List<Any?>) ?: emptyList()
    private fun Any?.int() = (this as? Number)?.toInt() ?: 0

    fun verify(aab: File, expectedManifest: AxmlElement, expectedXml: Map<String, AxmlElement>, attrIds: (String) -> Int, res: List<ArscWriter.Res>, resIds: Map<String, Int>, apk: File) {
        ZipFile(aab).use { z ->
            val names = z.entries().toList().filter { !it.isDirectory }.map { it.name }
            fun bytes(n: String) = z.getInputStream(z.getEntry(n) ?: error("falta $n no AAB")).readBytes()
            // layout
            val allowed = Regex("^(BundleConfig\\.pb|META-INF/.+|base/(manifest/AndroidManifest\\.xml|resources\\.pb|dex/classes\\d*\\.dex|res/.+|root/.+|assets/.+|lib/.+))$")
            names.forEach { check(allowed.matches(it)) { "entrada fora do formato de bundle: $it" } }
            check(names.any { it == "base/dex/classes.dex" }) { "sem base/dex/classes.dex" }
            val rootReserved = Regex("^base/root/(AndroidManifest\\.xml|resources\\.arsc|classes\\d*\\.dex|res/.*|assets/.*|lib/.*|META-INF/.*)$")
            names.forEach { check(!rootReserved.matches(it)) { "nome reservado em root/: $it" } }
            // BundleConfig
            val cfg = decode("android.bundle.BundleConfig", bytes("BundleConfig.pb"))
            check(cfg["bundletool"].m()["version"] == AabPackager.BUNDLETOOL_VERSION) { "BundleConfig sem versão: $cfg" }
            // manifest: same tree as the APK's binary manifest
            val xml = decode("aapt.pb.XmlNode", bytes("base/manifest/AndroidManifest.xml"))
            val rootEl = xml["element"].m()
            check(rootEl["namespace_declaration"].l().any { it.m()["uri"] == AndroidBinaryXml.ANDROID_NS && it.m()["prefix"] == "android" }) { "namespace android ausente" }
            fun compare(e: AxmlElement, p: Map<String, Any?>, path: String) {
                check(p["name"] == e.name) { "$path: elemento ${p["name"]} != ${e.name}" }
                val attrs = p["attribute"].l().map { it.m() }
                check(attrs.size == e.attrs.size) { "$path/${e.name}: ${attrs.size} atributos != ${e.attrs.size}" }
                for (a in e.attrs) {
                    val pa = attrs.firstOrNull { it["name"] == a.name } ?: error("$path/${e.name}: falta ${a.name}")
                    val where = "$path/${e.name}@${a.name}"
                    check((pa["namespace_uri"] ?: "") == (if (a.androidNs) AndroidBinaryXml.ANDROID_NS else "")) { "$where: namespace" }
                    check(pa["resource_id"].int() == (if (a.androidNs) attrIds(a.name) else 0)) { "$where: resource_id ${pa["resource_id"]}" }
                    val item = pa["compiled_item"].m(); val prim = item["prim"].m()
                    when (a.type) {
                        AxmlElement.TYPE_STRING -> check(pa["value"] == a.raw && item.isEmpty()) { "$where: string" }
                        AxmlElement.TYPE_INT_DEC -> check(prim["int_decimal_value"].int() == a.data && pa["value"] == a.data.toString()) { "$where: int $pa" }
                        AxmlElement.TYPE_INT_HEX -> check(prim["int_hexadecimal_value"].int() == a.data) { "$where: hex $pa" }
                        AxmlElement.TYPE_INT_BOOLEAN -> check((prim["boolean_value"] == true) == (a.data != 0) && prim.containsKey("boolean_value")) { "$where: bool $pa" }
                        AxmlElement.TYPE_REFERENCE -> {
                            val id = item["ref"].m()["id"].int()
                            check(id == a.data) { "$where: ref" }
                            check(id ushr 24 == 0x01 || resIds.containsValue(id)) { "$where: referência a recurso inexistente 0x${Integer.toHexString(id)}" }
                        }
                        else -> error("$where: tipo ${a.type}")
                    }
                }
                val kids = p["child"].l().map { it.m()["element"].m() }
                check(kids.size == e.children.size) { "$path/${e.name}: filhos" }
                e.children.forEachIndexed { i, c -> compare(c, kids[i], "$path/${e.name}") }
            }
            compare(expectedManifest, rootEl, "")
            // XML resources (adaptive icon), also protobuf XML in a bundle
            for ((path, tree) in expectedXml) {
                val el = decode("aapt.pb.XmlNode", bytes("base/$path"))["element"].m()
                check(el["namespace_declaration"].l().any { it.m()["uri"] == AndroidBinaryXml.ANDROID_NS }) { "$path: namespace android ausente" }
                compare(tree, el, path)
            }
            // resources
            val table = decode("aapt.pb.ResourceTable", bytes("base/resources.pb"))
            val pkgs = table["package"].l().map { it.m() }
            check(pkgs.size == 1 && pkgs[0]["package_id"].m()["id"].int() == 0x7f) { "pacote de recursos" }
            val found = HashMap<String, Pair<Int, Map<String, Any?>>>()
            for (t in pkgs[0]["type"].l().map { it.m() }) {
                val tid = t["type_id"].m()["id"].int()
                for (e in t["entry"].l().map { it.m() }) {
                    val id = (0x7f shl 24) or (tid shl 16) or e["entry_id"].m()["id"].int()
                    found["${t["name"]}/${e["name"]}"] = id to e["config_value"].l().single().m()["value"].m()["item"].m()
                }
            }
            check(found.keys == resIds.keys) { "recursos ${found.keys} != ${resIds.keys}" }
            for (r in res) {
                val (id, item) = found["${r.type}/${r.name}"]!!
                check(id == resIds["${r.type}/${r.name}"]) { "id de ${r.type}/${r.name}" }
                if (r.value.startsWith("res/")) {
                    val type = if (r.value.endsWith(".xml")) "PROTO_XML" else "PNG"
                    check(item["file"].m()["path"] == r.value && item["file"].m()["type"].toString() == type) { "arquivo de ${r.name}: $item" }
                    check("base/${r.value}" in names) { "falta base/${r.value}" }
                } else check(item["str"].m()["value"] == r.value) { "string ${r.name}" }
            }
            // same code and java resources as the APK
            ZipFile(apk).use { a ->
                val apkNames = a.entries().toList().map { it.name }.toSet()
                val dexA = apkNames.filter { it.matches(Regex("classes\\d*\\.dex")) }.toSet()
                val dexB = names.filter { it.startsWith("base/dex/") }.map { it.removePrefix("base/dex/") }.toSet()
                check(dexA == dexB) { "dex do APK $dexA != AAB $dexB" }
                for (d in dexA) check(a.getInputStream(a.getEntry(d)).readBytes().contentEquals(bytes("base/dex/$d"))) { "$d difere do APK" }
                val rootB = names.filter { it.startsWith("base/root/") }.map { it.removePrefix("base/root/") }.toSet()
                val rootA = apkNames.filter { !it.startsWith("META-INF/") && it !in dexA && it != "AndroidManifest.xml" && it != "resources.arsc" && !it.startsWith("res/") }.toSet()
                check(rootA == rootB) { "recursos java diferem: ${(rootA - rootB).take(5)} / ${(rootB - rootA).take(5)}" }
            }
            println("AAB verificado: ${names.size} entradas, manifesto e recursos conferem com os esquemas oficiais e com o APK")
        }
    }
}
