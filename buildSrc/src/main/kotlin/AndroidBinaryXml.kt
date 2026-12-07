import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encoder for Android binary XML (the compiled AndroidManifest.xml format, "AXML").
 * Written from the public format definitions in AOSP frameworks/base/libs/androidfw/include/androidfw/ResourceTypes.h.
 */
class AxmlElement(val name: String) {
    /** [raw] is the string value; [text] is the source form of a compiled value (used by the proto manifest of an App Bundle). */
    class Attr(val androidNs: Boolean, val name: String, val resId: Int, val type: Int, val data: Int, val raw: String?, val text: String? = null)
    val attrs = ArrayList<Attr>()
    val children = ArrayList<AxmlElement>()

    fun str(name: String, value: String, android: Boolean = true) = apply { attrs.add(Attr(android, name, 0, TYPE_STRING, 0, value)) }
    fun int(name: String, value: Int) = apply { attrs.add(Attr(true, name, 0, TYPE_INT_DEC, value, null)) }
    fun hex(name: String, value: Int) = apply { attrs.add(Attr(true, name, 0, TYPE_INT_HEX, value, null)) }
    fun bool(name: String, value: Boolean) = apply { attrs.add(Attr(true, name, 0, TYPE_INT_BOOLEAN, if (value) -1 else 0, null)) }
    fun ref(name: String, id: Int, text: String) = apply { attrs.add(Attr(true, name, 0, TYPE_REFERENCE, id, null, text)) }
    fun child(name: String, block: AxmlElement.() -> Unit = {}): AxmlElement = AxmlElement(name).also { it.block(); children.add(it) }

    companion object {
        const val TYPE_REFERENCE = 0x01
        const val TYPE_STRING = 0x03
        const val TYPE_INT_DEC = 0x10
        const val TYPE_INT_HEX = 0x11
        const val TYPE_INT_BOOLEAN = 0x12
    }
}

object AndroidBinaryXml {
    const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

    fun encode(root: AxmlElement, attrIds: (String) -> Int): ByteArray {
        // 1. collect android attribute names (with resource ids) first, then other strings
        val androidAttrNames = LinkedHashSet<String>()
        fun collect(e: AxmlElement) { e.attrs.filter { it.androidNs }.forEach { androidAttrNames.add(it.name) }; e.children.forEach { collect(it) } }
        collect(root)
        val strings = ArrayList<String>(androidAttrNames)
        val ids = androidAttrNames.map { attrIds(it) }
        fun idx(s: String): Int { val i = strings.indexOf(s); if (i >= 0) return i; strings.add(s); return strings.size - 1 }
        idx("android"); idx(ANDROID_NS)
        fun collect2(e: AxmlElement) {
            idx(e.name)
            e.attrs.forEach { idx(it.name); it.raw?.let { r -> idx(r) } }
            e.children.forEach { collect2(it) }
        }
        collect2(root)

        val body = ByteArrayOutputStream()
        body.write(stringPool(strings))
        // resource map
        run {
            val b = le(8 + ids.size * 4)
            b.putShort(0x0180); b.putShort(8); b.putInt(8 + ids.size * 4)
            ids.forEach { b.putInt(it) }
            body.write(b.array())
        }
        val nsPrefix = idx("android"); val nsUri = idx(ANDROID_NS)
        run {
            val b = le(24); b.putShort(0x0100); b.putShort(16); b.putInt(24); b.putInt(1); b.putInt(-1); b.putInt(nsPrefix); b.putInt(nsUri)
            body.write(b.array())
        }
        var line = 2
        fun write(e: AxmlElement) {
            val attrs = e.attrs.sortedWith(compareBy<AxmlElement.Attr> { if (it.androidNs) attrIds(it.name).toLong() and 0xffffffffL else Long.MAX_VALUE }.thenBy { it.name })
            val size = 36 + attrs.size * 20
            val b = le(size)
            b.putShort(0x0102); b.putShort(16); b.putInt(size); b.putInt(line++); b.putInt(-1)
            b.putInt(-1); b.putInt(idx(e.name))
            b.putShort(20); b.putShort(20); b.putShort(attrs.size.toShort()); b.putShort(0); b.putShort(0); b.putShort(0)
            for (a in attrs) {
                b.putInt(if (a.androidNs) nsUri else -1)
                b.putInt(idx(a.name))
                b.putInt(if (a.raw != null) idx(a.raw) else -1)
                b.putShort(8); b.put(0); b.put(a.type.toByte())
                b.putInt(if (a.type == AxmlElement.TYPE_STRING) idx(a.raw!!) else a.data)
            }
            body.write(b.array())
            e.children.forEach { write(it) }
            val c = le(24); c.putShort(0x0103); c.putShort(16); c.putInt(24); c.putInt(line++); c.putInt(-1); c.putInt(-1); c.putInt(idx(e.name))
            body.write(c.array())
        }
        write(root)
        run {
            val b = le(24); b.putShort(0x0101); b.putShort(16); b.putInt(24); b.putInt(line); b.putInt(-1); b.putInt(nsPrefix); b.putInt(nsUri)
            body.write(b.array())
        }
        val all = body.toByteArray()
        val h = le(8); h.putShort(0x0003); h.putShort(8); h.putInt(8 + all.size)
        return h.array() + all
    }

    fun le(n: Int): ByteBuffer = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)

    /** UTF-16 string pool chunk. */
    fun stringPool(strings: List<String>, utf8: Boolean = false): ByteArray {
        val data = ByteArrayOutputStream()
        val offsets = IntArray(strings.size)
        for ((i, s) in strings.withIndex()) {
            offsets[i] = data.size()
            if (utf8) {
                val bytes = s.toByteArray(Charsets.UTF_8)
                fun len(n: Int) { if (n > 0x7f) { data.write(((n shr 8) and 0x7f) or 0x80); data.write(n and 0xff) } else data.write(n) }
                len(s.length); len(bytes.size); data.write(bytes); data.write(0)
            } else {
                val n = s.length
                if (n > 0x7fff) { data.write(((n shr 16) and 0xff)); data.write(((n shr 24) and 0x7f) or 0x80) }
                data.write(n and 0xff); data.write((n shr 8) and 0xff)
                for (c in s) { data.write(c.code and 0xff); data.write(c.code shr 8) }
                data.write(0); data.write(0)
            }
        }
        while (data.size() % 4 != 0) data.write(0)
        val headerSize = 28
        val stringsStart = headerSize + strings.size * 4
        val size = stringsStart + data.size()
        val b = le(stringsStart)
        b.putShort(0x0001); b.putShort(headerSize.toShort()); b.putInt(size)
        b.putInt(strings.size); b.putInt(0); b.putInt(if (utf8) 0x100 else 0); b.putInt(stringsStart); b.putInt(0)
        offsets.forEach { b.putInt(it) }
        return b.array() + data.toByteArray()
    }
}

/** Minimal resources.arsc writer: one package (0x7f) with file-based and string resources in the default configuration. */
object ArscWriter {
    class Res(val type: String, val name: String, val value: String)

    /** Returns arsc bytes and the resource ids by "type/name". */
    fun write(packageName: String, resources: List<Res>): Pair<ByteArray, Map<String, Int>> {
        val types = resources.map { it.type }.distinct()
        val keys = resources.map { it.name }.distinct()
        val values = resources.map { it.value }.distinct()
        val ids = HashMap<String, Int>()
        val pkg = java.io.ByteArrayOutputStream()
        val typePool = AndroidBinaryXml.stringPool(types, utf8 = true)
        val keyPool = AndroidBinaryXml.stringPool(keys, utf8 = true)
        val pkgHeaderSize = 288
        val chunks = java.io.ByteArrayOutputStream()
        for ((ti, t) in types.withIndex()) {
            val entries = resources.filter { it.type == t }
            val typeId = ti + 1
            // TypeSpec
            run {
                val size = 16 + entries.size * 4
                val b = AndroidBinaryXml.le(size)
                b.putShort(0x0202); b.putShort(16); b.putInt(size); b.put(typeId.toByte()); b.put(0); b.putShort(0); b.putInt(entries.size)
                entries.forEach { b.putInt(0) }
                chunks.write(b.array())
            }
            // Type
            run {
                val headerSize = 20 + 64
                val entriesStart = headerSize + entries.size * 4
                val entrySize = 16
                val size = entriesStart + entries.size * entrySize
                val b = AndroidBinaryXml.le(size)
                b.putShort(0x0201); b.putShort(headerSize.toShort()); b.putInt(size)
                b.put(typeId.toByte()); b.put(0); b.putShort(0); b.putInt(entries.size); b.putInt(entriesStart)
                b.putInt(64); repeat(60) { b.put(0) }
                for (i in entries.indices) b.putInt(i * entrySize)
                for ((ei, e) in entries.withIndex()) {
                    b.putShort(8); b.putShort(0); b.putInt(keys.indexOf(e.name))
                    b.putShort(8); b.put(0); b.put(AxmlElement.TYPE_STRING.toByte()); b.putInt(values.indexOf(e.value))
                    ids["${e.type}/${e.name}"] = (0x7f shl 24) or (typeId shl 16) or ei
                }
                chunks.write(b.array())
            }
        }
        val pkgSize = pkgHeaderSize + typePool.size + keyPool.size + chunks.size()
        val ph = AndroidBinaryXml.le(pkgHeaderSize)
        ph.putShort(0x0200); ph.putShort(pkgHeaderSize.toShort()); ph.putInt(pkgSize); ph.putInt(0x7f)
        val nameChars = packageName.toCharArray()
        for (i in 0 until 128) ph.putShort(if (i < nameChars.size) nameChars[i].code.toShort() else 0)
        ph.putInt(pkgHeaderSize); ph.putInt(types.size); ph.putInt(pkgHeaderSize + typePool.size); ph.putInt(keys.size); ph.putInt(0)
        pkg.write(ph.array()); pkg.write(typePool); pkg.write(keyPool); pkg.write(chunks.toByteArray())
        val valuePool = AndroidBinaryXml.stringPool(values, utf8 = true)
        val total = 12 + valuePool.size + pkg.size()
        val h = AndroidBinaryXml.le(12); h.putShort(0x0002); h.putShort(12); h.putInt(total); h.putInt(1)
        return (h.array() + valuePool + pkg.toByteArray()) to ids
    }
}
