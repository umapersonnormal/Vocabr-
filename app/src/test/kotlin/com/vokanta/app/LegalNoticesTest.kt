package com.vokanta.app

import org.junit.Assert.assertTrue
import org.junit.Test

/** The license notices required by the reused components must ship inside the app, complete. */
class LegalNoticesTest {
    private val text = LicensesScreen.text()

    @Test fun creditsFileShipsWithTheApp() {
        assertTrue("LICENCAS_E_CREDITOS.txt ausente do app", text.length > 20000 && text.contains("VOKANTA - LICENÇAS, DIREITOS AUTORAIS E CRÉDITOS"))
    }

    @Test fun requiredNoticesAreComplete() {
        val required = listOf(
            // OpenUtau (MIT): copyright line + permission notice
            "Copyright (c) 2014 StAkira",
            "The above copyright notice and this permission notice shall be included in all",
            // CMUdict (BSD, CMU)
            "Copyright (C) 1993-2015 Carnegie Mellon University. All rights reserved.",
            "2. Redistributions in binary form must reproduce the above copyright",
            // kotlin-stdlib third-party parts
            "Copyright (c) 2007-present, Stephen Colebourne & Michael Nascimento Santos",
            "Boost Software License - Version 1.0",
            // R8 / D8
            "Copyright (c) 2016, the R8 project authors.",
            // Apache License 2.0 full text
            "TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION",
            "END OF TERMS AND CONDITIONS",
        )
        for (r in required) assertTrue("aviso ausente: $r", text.contains(r))
    }

    @Test fun everyBundledComponentIsListed() {
        // runtime libraries (gradle :app:dependencies --configuration runtimeClasspath)
        for (lib in listOf("kotlin-stdlib:2.1.21", "org.jetbrains:annotations:13.0", "org.yaml:snakeyaml:2.3")) assertTrue("biblioteca não listada: $lib", text.contains(lib))
        // bundled data files
        val g2p = listOf("cmudict-arpabet.txt.gz", "arpabet-plus-dict.txt.gz", "arpabet-g2p.onnx", "arpabet-plus-g2p.onnx",
            "arpabet-phones.txt", "arpabet-plus-phones.txt", "arpasing.template.yaml")
        for (f in g2p) {
            assertTrue("arquivo não listado: $f", text.contains(f))
            assertTrue("arquivo listado não existe no app: $f", LegalNoticesTest::class.java.getResource("/com/vokanta/core/g2p/$f") != null)
        }
    }
}
