package com.vokanta.core.phonemizer

import org.junit.Assert.assertEquals
import org.junit.Test

/** Compares the Kotlin RNN-T evaluation with predictions made by onnxruntime on OpenUtau's ONNX files. */
class G2pModelTest {
    @Test fun matchesOnnxRuntimeReference() {
        val lines = javaClass.getResource("/g2p-onnx-reference.tsv")!!.readText().lines().filter { it.isNotBlank() }
        var n = 0
        for (l in lines) {
            val (model, word, expected) = l.split('\t').let { Triple(it[0], it[1], it.getOrElse(2) { "" }) }
            val pack = if (model == "arpabet-plus") ArpabetPlusG2p else ArpabetOovG2p
            assertEquals("$model $word", expected, pack.predict(word).joinToString(" "))
            n++
        }
        assertEquals(38, n)
    }

    @Test fun dictionaryLookups() {
        assertEquals("m ao r", ArpabetPlusG2p.query("more")!!.joinToString(" "))
        assertEquals("g uh d", ArpabetPlusG2p.query("good")!!.joinToString(" "))
        assertEquals("k r oy dr oy", ArpabetPlusG2p.query("kroidroi")!!.joinToString(" "))
        assertEquals("r eh d", ArpabetOovG2p.query("read")!!.joinToString(" "))
    }
}
