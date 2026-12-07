package com.vokanta.core.voicebank

import com.vokanta.core.phonemizer.PhoneticSystemDetector
import com.vokanta.core.testutil.SyntheticVoicebank
import com.vokanta.core.util.TextDecoding
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VoicebankTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fixture(name: String) = File(javaClass.getResource("/openutau/$name/character.txt")!!.toURI()).parentFile

    @Test fun otoParsingAllFields() {
        val o = VoicebankLoader.parseOto("_か.wav=か,27,81,46,19,-10", 0, "oto.ini", "", null)
        assertTrue(o.isValid)
        assertEquals("か", o.alias); assertEquals("_か.wav", o.wav)
        assertEquals(27.0, o.offset, 0.0); assertEquals(81.0, o.consonant, 0.0); assertEquals(46.0, o.cutoff, 0.0)
        assertEquals(19.0, o.preutter, 0.0); assertEquals(-10.0, o.overlap, 0.0)
        val empty = VoicebankLoader.parseOto("a.wav=,,,,,", 0, "oto.ini", "", null)
        assertEquals("a", empty.alias)
        val bad = VoicebankLoader.parseOto("a.wav=a,x,1,1,1,1", 3, "oto.ini", "", null)
        assertFalse(bad.isValid); assertTrue(bad.error.contains("offset"))
        assertFalse(VoicebankLoader.parseOto("garbage", 0, "oto.ini", "", null).isValid)
    }

    @Test fun shiftJisFixtureAndSubbanks() {
        val vb = VoicebankLoader.load(fixture("ja_cvvc"), "ja_cvvc", checkWav = false)
        assertTrue(vb.otos.size > 100)
        assertTrue(vb.subbanks.size >= 11)
        assertEquals(setOf("", "強", "弱"), vb.colors.toSet())
        // tone C4 (60) maps to suffix _C4, A3 to _A3, strong color picks _強B3
        assertEquals("か_C4", vb.tryGetMappedOto("か", 60, "")?.alias)
        assertEquals("か_A3", vb.tryGetMappedOto("か", 57, "")?.alias)
        assertEquals("a k_強B3", vb.tryGetMappedOto("a k", 60, "強")?.alias)
        assertEquals("か", vb.tryGetMappedOto("か", 60, "")?.phonetic)
    }

    @Test fun missingWavsAreReported() {
        val vb = VoicebankLoader.load(fixture("ja_cv"), "ja_cv", checkWav = true)
        assertTrue(vb.otos.isEmpty())
        assertTrue(vb.errors.any { it.contains("ausente") })
    }

    @Test fun syntheticBankLoadsAndCatalogsSamples() {
        val dir = SyntheticVoicebank.create(tmp.newFolder("bank"), "cv").dir
        val vb = VoicebankLoader.load(dir)
        assertEquals("テスト音源", vb.name)
        assertEquals(TextDecoding.SHIFT_JIS, vb.textFileEncoding)
        val oto = vb.tryGetOto("か")!!
        assertTrue(File(oto.file).isFile)
        assertEquals("ja", vb.language)
        assertEquals("ja-cv", PhoneticSystemDetector.analyze(vb).phonemizerId)
    }

    @Test fun detectsVcvAndCvvc() {
        assertEquals("ja-vcv", PhoneticSystemDetector.analyze(VoicebankLoader.load(fixture("ja_vcv"), checkWav = false)).phonemizerId)
        assertEquals("ja-cvvc", PhoneticSystemDetector.analyze(VoicebankLoader.load(fixture("ja_cvvc"), checkWav = false)).phonemizerId)
        assertEquals("en-arpa", PhoneticSystemDetector.analyze(VoicebankLoader.load(fixture("en_arpa"), checkWav = false)).phonemizerId)
    }

    @Test fun zipInstallWithShiftJisNamesAndInstallTxt() {
        val src = SyntheticVoicebank.create(tmp.newFolder("src"), "cv").dir
        val zip = tmp.newFile("bank.zip")
        ZipOutputStream(zip.outputStream(), TextDecoding.SHIFT_JIS).use { zo ->
            zo.putNextEntry(ZipEntry("install.txt")); zo.write("type=voiceset\nfolder=テスト\ncontentsdir=テスト\n".toByteArray(TextDecoding.SHIFT_JIS)); zo.closeEntry()
            src.listFiles()!!.forEach { f -> zo.putNextEntry(ZipEntry("テスト/" + f.name)); zo.write(f.readBytes()); zo.closeEntry() }
        }
        val lib = tmp.newFolder("lib")
        val res = VoicebankInstaller(lib).installZip(zip)
        assertEquals(1, res.installedDirs.size)
        val dir = res.installedDirs[0]
        assertEquals("テスト", dir.name)
        assertTrue(File(dir, "_か.wav").isFile)
        val vb = VoicebankLoader.load(dir)
        assertNotNull(vb.tryGetOto("か"))
        assertTrue(vb.errors.isEmpty())
        // original untouched
        assertTrue(File(src, "_か.wav").isFile)
    }

    @Test fun zipWithoutVoicebankFails() {
        val zip = tmp.newFile("x.zip")
        ZipOutputStream(zip.outputStream()).use { zo -> zo.putNextEntry(ZipEntry("readme.txt")); zo.write("hi".toByteArray()); zo.closeEntry() }
        try { VoicebankInstaller(tmp.newFolder("lib2")).installZip(zip); fail() } catch (e: java.io.IOException) {
            assertTrue(e.message!!.contains("voicebank"))
        }
    }

    @Test fun corruptZipFails() {
        val zip = tmp.newFile("c.zip"); zip.writeBytes(ByteArray(100) { it.toByte() })
        try { VoicebankInstaller(tmp.newFolder("lib3")).installZip(zip); fail() } catch (e: java.io.IOException) { }
    }
}

class VoicebankTermsTest {
    @org.junit.Test fun readmeAndTermsAreFoundAndDecoded() {
        val dir = java.nio.file.Files.createTempDirectory("vbterms").toFile()
        java.io.File(dir, "character.txt").writeText("name=x")
        java.io.File(dir, "readme.txt").writeBytes("非商用のみ".toByteArray(com.vokanta.core.util.TextDecoding.SHIFT_JIS))
        // UTF-16LE with BOM, as some voicebanks ship their license
        java.io.File(dir, "使用許諾条件.txt").writeBytes(byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "商用利用は別途許諾".toByteArray(Charsets.UTF_16LE))
        java.io.File(dir, "install.txt").writeText("type=voiceset")
        java.io.File(dir, "notes.txt").writeText("not terms")
        val terms = com.vokanta.core.voicebank.VoicebankLoader.findTermsFiles(dir).toMap()
        org.junit.Assert.assertEquals(setOf("readme.txt", "使用許諾条件.txt"), terms.keys)
        org.junit.Assert.assertEquals("非商用のみ", terms["readme.txt"])
        org.junit.Assert.assertEquals("商用利用は別途許諾", terms["使用許諾条件.txt"])
    }
}
