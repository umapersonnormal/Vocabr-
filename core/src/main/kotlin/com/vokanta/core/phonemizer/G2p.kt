package com.vokanta.core.phonemizer

import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/**
 * Grapheme-to-phoneme interfaces and implementations, ported from OpenUtau.Api (IG2p, G2pDictionary,
 * G2pFallbacks, G2pRemapper, G2pPack) — MIT, Copyright (c) 2014 StAkira and contributors.
 */
interface IG2p {
    fun isValidSymbol(symbol: String): Boolean
    fun isVowel(symbol: String): Boolean
    fun isGlide(symbol: String): Boolean
    fun query(grapheme: String): Array<String>?
}

/** Dictionary: graphemes -> phonemes; phonemes not declared as symbols are dropped (as OpenUtau's trie builder). Later entries replace earlier ones. */
class G2pDictionary private constructor(
    private val entries: Map<String, Array<String>>,
    private val symbols: Map<String, Boolean>,
    private val glides: Set<String>,
) : IG2p {
    override fun isValidSymbol(symbol: String) = symbols.containsKey(symbol)
    override fun isVowel(symbol: String) = symbols[symbol] == true
    override fun isGlide(symbol: String) = glides.contains(symbol)
    override fun query(grapheme: String): Array<String>? = entries[grapheme]?.clone()

    class Builder {
        private val entries = HashMap<String, Array<String>>()
        private val symbols = HashMap<String, Boolean>()
        private val glides = HashSet<String>()
        fun addSymbol(symbol: String, type: String?) = apply {
            symbols[symbol] = type == "vowel"
            if (type == "semivowel" || type == "liquid") glides.add(symbol) else glides.remove(symbol)
        }
        fun addSymbol(symbol: String, isVowel: Boolean) = apply { symbols[symbol] = isVowel }
        fun addEntry(grapheme: String, phonemes: List<String>) = apply {
            entries[grapheme] = phonemes.filter { symbols.containsKey(it) }.toTypedArray()
        }
        /** Loads the OpenUtau YAML dictionary format (symbols: [{symbol, type}], entries: [{grapheme, phonemes}]). */
        fun loadYaml(text: String) = apply {
            val root = Yaml(LoaderOptions()).load<Any?>(text) as? Map<*, *> ?: return@apply
            (root["symbols"] as? List<*>)?.forEach { s ->
                val m = s as? Map<*, *> ?: return@forEach
                val sym = m["symbol"]?.toString() ?: return@forEach
                addSymbol(sym, m["type"]?.toString())
            }
            (root["entries"] as? List<*>)?.forEach { e ->
                val m = e as? Map<*, *> ?: return@forEach
                val g = m["grapheme"]?.toString() ?: return@forEach
                val ph = (m["phonemes"] as? List<*>)?.map { it.toString() } ?: return@forEach
                addEntry(g, ph)
            }
        }
        fun build() = G2pDictionary(entries, symbols, glides)
    }

    companion object { fun builder() = Builder() }
}

class G2pFallbacks(private val dicts: List<IG2p>) : IG2p {
    override fun isValidSymbol(symbol: String) = dicts.any { it.isValidSymbol(symbol) }
    override fun isVowel(symbol: String) = dicts.firstOrNull { it.isValidSymbol(symbol) }?.isVowel(symbol) ?: false
    override fun isGlide(symbol: String) = dicts.firstOrNull { it.isValidSymbol(symbol) }?.isGlide(symbol) ?: false
    override fun query(grapheme: String): Array<String>? { for (d in dicts) d.query(grapheme)?.let { return it }; return null }
}

class G2pRemapper(private val mapped: IG2p, private val symbols: Map<String, Boolean>, private val replacements: Map<String, String>) : IG2p {
    override fun isValidSymbol(symbol: String) = symbols.containsKey(symbol)
    override fun isVowel(symbol: String) = symbols[symbol] == true
    override fun isGlide(symbol: String) = false
    override fun query(grapheme: String): Array<String>? {
        val p = mapped.query(grapheme)?.clone() ?: return null
        for (i in p.indices) replacements[p[i]]?.let { p[i] = it }
        return p
    }
}

/**
 * Dictionary + neural fallback, port of OpenUtau.Api.G2pPack. Words missing from the dictionary are predicted
 * with the bundled RNN-Transducer model (same ONNX weights as OpenUtau, evaluated by [RnntG2pModel]).
 */
open class G2pPack(
    private val dictResource: String,
    phonesResource: String,
    modelResource: String,
    private val graphemes: List<String>,
    private val phonemes: List<String>,
) : IG2p {
    private val symbols = LinkedHashMap<String, String>()
    private val dict: CompactDictionary by lazy { loadDict() }
    private val model: RnntG2pModel? = try { res(modelResource)?.use { RnntG2pModel(it.readBytes()) } } catch (e: Exception) { null }
    private val graphemeIndexes: Map<String, Int> = graphemes.drop(4).mapIndexed { i, g -> g to i + 4 }.toMap()
    private val predCache = HashMap<String, Array<String>>()
    private val punct = Regex("^\\p{P}$")

    init {
        res(phonesResource)?.bufferedReader()?.useLines { lines ->
            lines.map { it.trim().split(Regex("\\s+")) }.filter { it.size == 2 }.forEach { symbols[removeTailDigits(it[0].lowercase())] = it[1] }
        }
    }

    private fun loadDict(): CompactDictionary {
        val b = CompactDictionary.Builder(symbols.keys.toList())
        res(dictResource)?.let { GZIPInputStream(it, 1 shl 16) }?.bufferedReader(Charsets.UTF_8)?.useLines { lines ->
            for (line in lines) {
                if (line.startsWith(";;;")) continue
                val sep = line.indexOf("  ")
                if (sep <= 0) continue
                b.add(line.substring(0, sep).trim().lowercase(), line.substring(sep + 2).trim().split(' ').map { removeTailDigits(it.lowercase()) })
            }
        }
        return b.build()
    }

    private fun res(name: String): InputStream? = G2pPack::class.java.getResourceAsStream("/com/vokanta/core/g2p/$name")

    override fun isValidSymbol(symbol: String) = symbols.containsKey(symbol)
    override fun isVowel(symbol: String) = symbols[symbol] == "vowel"
    override fun isGlide(symbol: String) = symbols[symbol] == "semivowel" || symbols[symbol] == "liquid"

    override fun query(grapheme: String): Array<String>? {
        if (grapheme.isEmpty() || punct.matches(grapheme)) return null
        dict.query(grapheme)?.let { return it }
        synchronized(predCache) { predCache[grapheme]?.let { return it.clone() } }
        val p = predict(grapheme)
        if (p.isEmpty()) return null
        synchronized(predCache) { predCache[grapheme] = p }
        return p.clone()
    }

    fun predict(grapheme: String): Array<String> {
        val m = model ?: return emptyArray()
        val src = grapheme.lowercase().mapNotNull { graphemeIndexes[it.toString()] }.toIntArray()
        if (src.isEmpty()) return emptyArray()
        return m.decode(src).map { phonemes[it] }.toTypedArray()
    }

    companion object {
        fun removeTailDigits(s: String): String = s.trimEnd { it.isDigit() }
    }
}

object ArpabetPlusG2p : G2pPack(
    "arpabet-plus-dict.txt.gz", "arpabet-plus-phones.txt", "arpabet-plus-g2p.onnx",
    listOf("", "", "", "", "'", "-") + ('a'..'z').map { it.toString() } + ('A'..'Z').map { it.toString() },
    listOf("", "", "", "", "aa", "ae", "ah", "ao", "aw", "ax", "ay", "b", "ch", "d", "dh", "dr", "dx", "eh", "er", "ey", "f", "g", "hh", "ih", "iy", "jh",
        "k", "l", "m", "n", "ng", "ow", "oy", "p", "q", "r", "s", "sh", "t", "th", "tr", "uh", "uw", "v", "w", "y", "z", "zh"),
)

object ArpabetOovG2p : G2pPack(
    "cmudict-arpabet.txt.gz", "arpabet-phones.txt", "arpabet-g2p.onnx",
    listOf("", "", "", "", "'", "-") + ('a'..'z').map { it.toString() },
    listOf("", "", "", "", "aa", "ae", "ah", "ao", "aw", "ay", "b", "ch", "d", "dh", "eh", "er", "ey", "f", "g", "hh", "ih", "iy", "jh",
        "k", "l", "m", "n", "ng", "ow", "oy", "p", "r", "s", "sh", "t", "th", "uh", "uw", "v", "w", "y", "z", "zh"),
)

/**
 * Memory-compact dictionary (keys as sorted UTF-8 bytes, phonemes as symbol indices, binary search):
 * ~10 MB for the 420k-entry ARPAbet+ dictionary instead of ~70 MB with a HashMap of strings.
 * Same semantics as OpenUtau's trie builder: unknown phoneme symbols are dropped and later entries replace earlier ones.
 */
class CompactDictionary private constructor(
    private val keys: ByteArray, private val keyOff: IntArray,
    private val phs: ByteArray, private val phOff: IntArray, private val symbols: List<String>,
) {
    val size get() = keyOff.size - 1

    fun query(word: String): Array<String>? {
        val k = word.toByteArray(Charsets.UTF_8)
        var lo = 0; var hi = size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val c = cmp(keys, keyOff[mid], keyOff[mid + 1], k, 0, k.size)
            if (c == 0) return Array(phOff[mid + 1] - phOff[mid]) { symbols[phs[phOff[mid] + it].toInt()] }
            if (c < 0) lo = mid + 1 else hi = mid - 1
        }
        return null
    }

    class Builder(private val symbols: List<String>) {
        private val index = symbols.withIndex().associate { it.value to it.index }
        private var kb = ByteArray(1 shl 20); private var kn = 0
        private var pb = ByteArray(1 shl 20); private var pn = 0
        private var ko = IntArray(1 shl 16); private var po = IntArray(1 shl 16); private var n = 0

        fun add(key: String, phonemes: List<String>) {
            val k = key.toByteArray(Charsets.UTF_8)
            if (n + 2 > ko.size) { ko = ko.copyOf(ko.size * 2); po = po.copyOf(po.size * 2) }
            while (kn + k.size > kb.size) kb = kb.copyOf(kb.size * 2)
            ko[n] = kn; System.arraycopy(k, 0, kb, kn, k.size); kn += k.size
            po[n] = pn
            for (p in phonemes) {
                val i = index[p] ?: continue
                if (pn + 1 > pb.size) pb = pb.copyOf(pb.size * 2)
                pb[pn++] = i.toByte()
            }
            n++
            ko[n] = kn; po[n] = pn
        }

        fun build(): CompactDictionary {
            // stable sort by key; for equal keys keep the last added entry
            val order = (0 until n).toMutableList()
            order.sortWith { a, b -> cmp(kb, ko[a], ko[a + 1], kb, ko[b], ko[b + 1 ]) }
            val keep = ArrayList<Int>(n)
            for (i in order.indices) {
                val cur = order[i]
                if (i + 1 < order.size && cmp(kb, ko[cur], ko[cur + 1], kb, ko[order[i + 1]], ko[order[i + 1] + 1]) == 0) continue
                keep.add(cur)
            }
            val keyOff = IntArray(keep.size + 1); val phOff = IntArray(keep.size + 1)
            var ks = 0; var ps = 0
            for (e in keep) { ks += ko[e + 1] - ko[e]; ps += po[e + 1] - po[e] }
            val keys = ByteArray(ks); val phs = ByteArray(ps)
            var kp = 0; var pp = 0
            for ((j, e) in keep.withIndex()) {
                keyOff[j] = kp; phOff[j] = pp
                val kl = ko[e + 1] - ko[e]; System.arraycopy(kb, ko[e], keys, kp, kl); kp += kl
                val pl = po[e + 1] - po[e]; System.arraycopy(pb, po[e], phs, pp, pl); pp += pl
            }
            keyOff[keep.size] = kp; phOff[keep.size] = pp
            return CompactDictionary(keys, keyOff, phs, phOff, symbols)
        }
    }

    companion object {
        /** Unsigned lexicographic comparison of two byte ranges. */
        fun cmp(a: ByteArray, a0: Int, a1: Int, b: ByteArray, b0: Int, b1: Int): Int {
            val la = a1 - a0; val lb = b1 - b0
            for (i in 0 until minOf(la, lb)) {
                val x = a[a0 + i].toInt() and 0xff; val y = b[b0 + i].toInt() and 0xff
                if (x != y) return x - y
            }
            return la - lb
        }
    }
}

/**
 * Evaluates OpenUtau's G2P network (ONNX file, weights only are read) in plain Kotlin:
 * encoder = embedding + 2 bidirectional LSTM layers (hidden 64) + linear; decoder = embedding + 2 LSTM layers
 * (hidden 128) + linear; joint = linear(128) + tanh + linear(n_phonemes), greedy RNN-T decoding
 * (blank = 2, at most 48 output tokens), exactly as OpenUtau.Api.G2pPack.Predict drives the ONNX graph.
 */
class RnntG2pModel(onnx: ByteArray) {
    private class T(val dims: LongArray, val data: FloatArray)
    private val graph = OnnxWeights.parse(onnx)
    private val w: Map<String, T> = graph.weights.mapValues { T(it.value.first, it.value.second) }

    private fun t(name: String) = w[name] ?: throw IllegalStateException("peso ausente no modelo G2P: $name")
    private val encEmb = t("encoder.emb.weight"); private val decEmb = t("decoder.emb.weight")
    private val encFcB = t("encoder.fc.bias"); private val decFcB = t("decoder.fc.bias")
    private val jFB = t("decoder.joint.forward_layer.bias"); private val jPB = t("decoder.joint.project_layer.bias")
    // LSTM (inputs X, W, R, B) and MatMul (inputs A, weight) nodes in graph order: encoder x2, encoder fc,
    // decoder x2, decoder fc, joint forward, joint project.
    private val lstmNodes = graph.nodes.filter { it.first == "LSTM" }.map { it.second }
    private val matNodes = graph.nodes.filter { it.first == "MatMul" }.map { it.second }
    private val enc1 = Lstm(t(lstmNodes[0][1]), t(lstmNodes[0][2]), t(lstmNodes[0][3]))
    private val enc2 = Lstm(t(lstmNodes[1][1]), t(lstmNodes[1][2]), t(lstmNodes[1][3]))
    private val dec1 = Lstm(t(lstmNodes[2][1]), t(lstmNodes[2][2]), t(lstmNodes[2][3]))
    private val dec2 = Lstm(t(lstmNodes[3][1]), t(lstmNodes[3][2]), t(lstmNodes[3][3]))
    private val encFc = t(matNodes[0][1]); private val decFc = t(matNodes[1][1]); private val jF = t(matNodes[2][1]); private val jP = t(matNodes[3][1])

    private class Lstm(val W: T, val R: T, val B: T) {
        val dirs = W.dims[0].toInt(); val h = R.dims[2].toInt(); val inSize = W.dims[2].toInt()
        /** x: [seq][in] -> [seq][dirs*h] (forward then backward halves, as ONNX Y transposed+reshaped). */
        fun run(x: Array<FloatArray>): Array<FloatArray> {
            val n = x.size
            val out = Array(n) { FloatArray(dirs * h) }
            for (d in 0 until dirs) {
                val hs = FloatArray(h); val cs = FloatArray(h)
                val wOff = d * 4 * h * inSize; val rOff = d * 4 * h * h; val bOff = d * 8 * h
                val gates = FloatArray(4 * h)
                for (step in 0 until n) {
                    val ti = if (d == 0) step else n - 1 - step
                    val xt = x[ti]
                    for (g in 0 until 4 * h) {
                        var s = B.data[bOff + g] + B.data[bOff + 4 * h + g]
                        val wr = wOff + g * inSize
                        for (k in 0 until inSize) s += W.data[wr + k] * xt[k]
                        val rr = rOff + g * h
                        for (k in 0 until h) s += R.data[rr + k] * hs[k]
                        gates[g] = s
                    }
                    for (j in 0 until h) {
                        val i = sig(gates[j]); val o = sig(gates[h + j]); val f = sig(gates[2 * h + j]); val c = Math.tanh(gates[3 * h + j].toDouble()).toFloat()
                        cs[j] = f * cs[j] + i * c
                        hs[j] = o * Math.tanh(cs[j].toDouble()).toFloat()
                    }
                    System.arraycopy(hs, 0, out[ti], d * h, h)
                }
            }
            return out
        }
        private fun sig(v: Float) = (1.0 / (1.0 + Math.exp(-v.toDouble()))).toFloat()
    }

    private fun emb(e: T, idx: Int): FloatArray { val dim = e.dims[1].toInt(); return e.data.copyOfRange(idx * dim, idx * dim + dim) }
    private fun linear(x: FloatArray, m: T, b: T): FloatArray {
        val rows = m.dims[0].toInt(); val cols = m.dims[1].toInt()
        val y = b.data.copyOf()
        for (r in 0 until rows) { val v = x[r]; if (v == 0f) continue; val off = r * cols; for (c in 0 until cols) y[c] += v * m.data[off + c] }
        return y
    }

    fun decode(src: IntArray): List<Int> {
        val enc = enc2.run(enc1.run(Array(src.size) { emb(encEmb, src[it]) })).map { linear(it, encFc, encFcB) }
        val tgt = arrayListOf(2)
        var t = 0
        while (t < src.size && tgt.size < 48) {
            val d = dec2.run(dec1.run(Array(tgt.size) { emb(decEmb, tgt[it]) }))
            val dec = linear(d.last(), decFc, decFcB)
            val joint = enc[t] + dec
            val hidden = linear(joint, jF, jFB).map { Math.tanh(it.toDouble()).toFloat() }.toFloatArray()
            val logits = linear(hidden, jP, jPB)
            var best = 0
            for (i in logits.indices) if (logits[i] > logits[best]) best = i
            if (best != 2) tgt.add(best) else t++
        }
        return tgt.drop(1)
    }
}

/** Reads float initializers (name -> dims, data) from an ONNX model file with a minimal protobuf decoder. */
object OnnxWeights {
    private class Reader(val b: ByteArray, var p: Int, val end: Int) {
        fun more() = p < end
        fun varint(): Long { var r = 0L; var s = 0; while (true) { val x = b[p++].toInt() and 0xff; r = r or ((x and 0x7f).toLong() shl s); if (x < 0x80) return r; s += 7 } }
        fun bytes(): Reader { val n = varint().toInt(); val r = Reader(b, p, p + n); p += n; return r }
        fun skip(wire: Int) { when (wire) { 0 -> varint(); 1 -> p += 8; 2 -> { val n = varint().toInt(); p += n }; 5 -> p += 4; else -> throw IllegalStateException("wire $wire") } }
    }

    class Graph(val weights: Map<String, Pair<LongArray, FloatArray>>, val nodes: List<Pair<String, List<String>>>)

    fun read(bytes: ByteArray): Map<String, Pair<LongArray, FloatArray>> = parse(bytes).weights

    fun parse(bytes: ByteArray): Graph {
        val out = HashMap<String, Pair<LongArray, FloatArray>>()
        val nodes = ArrayList<Pair<String, List<String>>>()
        val m = Reader(bytes, 0, bytes.size)
        while (m.more()) {
            val key = m.varint(); val field = (key shr 3).toInt(); val wire = (key and 7).toInt()
            if (field == 7 && wire == 2) {
                val g = m.bytes()
                while (g.more()) {
                    val k2 = g.varint(); val f2 = (k2 shr 3).toInt(); val w2 = (k2 and 7).toInt()
                    when {
                        f2 == 5 && w2 == 2 -> tensor(g.bytes())?.let { out[it.first] = it.second }
                        f2 == 1 && w2 == 2 -> nodes.add(node(g.bytes()))
                        else -> g.skip(w2)
                    }
                }
            } else m.skip(wire)
        }
        return Graph(out, nodes)
    }

    private fun node(r: Reader): Pair<String, List<String>> {
        val inputs = ArrayList<String>(); var op = ""
        while (r.more()) {
            val k = r.varint(); val f = (k shr 3).toInt(); val w = (k and 7).toInt()
            when {
                f == 1 && w == 2 -> { val s = r.bytes(); inputs.add(String(s.b, s.p, s.end - s.p, Charsets.UTF_8)) }
                f == 4 && w == 2 -> { val s = r.bytes(); op = String(s.b, s.p, s.end - s.p, Charsets.UTF_8) }
                else -> r.skip(w)
            }
        }
        return op to inputs
    }

    private fun tensor(r: Reader): Pair<String, Pair<LongArray, FloatArray>>? {
        val dims = ArrayList<Long>(); var type = 0; var name = ""; var raw: ByteArray? = null; val floats = ArrayList<Float>()
        while (r.more()) {
            val k = r.varint(); val f = (k shr 3).toInt(); val w = (k and 7).toInt()
            when {
                f == 1 && w == 0 -> dims.add(r.varint())
                f == 1 && w == 2 -> { val s = r.bytes(); while (s.more()) dims.add(s.varint()) }
                f == 2 && w == 0 -> type = r.varint().toInt()
                f == 4 && w == 2 -> { val s = r.bytes(); val bb = ByteBuffer.wrap(s.b, s.p, s.end - s.p).order(ByteOrder.LITTLE_ENDIAN); while (bb.remaining() >= 4) floats.add(bb.float) }
                f == 8 && w == 2 -> { val s = r.bytes(); name = String(s.b, s.p, s.end - s.p, Charsets.UTF_8) }
                f == 9 && w == 2 -> { val s = r.bytes(); raw = s.b.copyOfRange(s.p, s.end) }
                else -> r.skip(w)
            }
        }
        if (type != 1) return null
        val data = raw?.let { rb -> val bb = ByteBuffer.wrap(rb).order(ByteOrder.LITTLE_ENDIAN); FloatArray(rb.size / 4) { bb.float } } ?: floats.toFloatArray()
        return name to (dims.toLongArray() to data)
    }
}
