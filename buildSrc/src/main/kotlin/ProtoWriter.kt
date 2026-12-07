import java.io.ByteArrayOutputStream

/** Minimal protocol-buffers (proto3 wire format) encoder for the few messages of an Android App Bundle. */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    private fun varint(v: Long) {
        var x = v
        while (x and 0x7fL.inv() != 0L) { out.write(((x and 0x7f) or 0x80).toInt()); x = x ushr 7 }
        out.write(x.toInt())
    }
    private fun tag(field: Int, wire: Int) = varint(((field shl 3) or wire).toLong())

    /** int32/uint32/enum/bool field (negative int32 is sign-extended to 64 bits, as protobuf does). */
    fun int(field: Int, v: Int) = apply { tag(field, 0); varint(v.toLong()) }
    fun uint(field: Int, v: Int) = apply { tag(field, 0); varint(v.toLong() and 0xffffffffL) }
    fun bool(field: Int, v: Boolean) = apply { tag(field, 0); varint(if (v) 1 else 0) }
    fun bytes(field: Int, b: ByteArray) = apply { tag(field, 2); varint(b.size.toLong()); out.write(b) }
    fun string(field: Int, s: String) = bytes(field, s.toByteArray(Charsets.UTF_8))
    fun message(field: Int, block: ProtoWriter.() -> Unit) = bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    companion object {
        fun of(block: ProtoWriter.() -> Unit): ByteArray = ProtoWriter().apply(block).toByteArray()
    }
}
