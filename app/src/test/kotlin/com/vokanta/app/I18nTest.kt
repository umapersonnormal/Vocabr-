package com.vokanta.app

import org.junit.Assert.*
import org.junit.Test
import java.util.Locale

/** Validates every translation: complete, non-empty, same format placeholders, actually translated. */
class I18nTest {
    private val ph = Regex("%[0-9]*[ds]")

    @Test fun allLanguagesComplete() {
        I18n.setLanguage("en")
        val english = I18n.keys.associateWith { I18n.t(it) }
        for ((code, name) in I18n.LANGS) {
            if (code == "pt-BR" || code == "en") continue
            val m = I18n.load(code)
            assertNotNull("missing file for $code ($name)", m)
            m!!
            assertEquals("keys of $code", I18n.keys - I18n.englishOnlyKeys, m.keys)
            for ((k, v) in m) {
                assertTrue("$code/$k empty", v.isNotBlank())
                assertEquals("$code/$k placeholders", ph.findAll(english[k]!!).map { it.value }.toList(), ph.findAll(v).map { it.value }.toList())
                if (ph.containsMatchIn(english[k]!!)) String.format(v, 3) // format strings must not throw
            }
            val same = m.count { (k, v) -> v == english[k] }
            assertTrue("$code looks untranslated ($same identical)", same < m.size / 4)
        }
    }

    @Test fun languageSelection() {
        assertEquals("ja", I18n.systemCode(Locale.JAPAN))
        assertEquals("zh-CN", I18n.systemCode(Locale.SIMPLIFIED_CHINESE))
        assertEquals("zh-TW", I18n.systemCode(Locale.TRADITIONAL_CHINESE))
        assertEquals("zh-TW", I18n.systemCode(Locale.forLanguageTag("zh-Hant-HK")))
        assertEquals("id", I18n.systemCode(Locale("in", "ID")))
        assertEquals("pt-BR", I18n.systemCode(Locale("pt", "PT")))
        assertEquals("en", I18n.systemCode(Locale("sv", "SE")))
        I18n.setLanguage("ja"); assertEquals("新規プロジェクト", I18n.t("new_project")); assertEquals("3 個のノートを選択中", I18n.f("selected_n", 3))
        I18n.setLanguage("th"); assertEquals("โปรเจกต์ใหม่", I18n.t("new_project"))
        I18n.setLanguage("pl"); assertEquals("Nowy projekt", I18n.t("new_project"))
        I18n.setLanguage("xx"); assertEquals("New project", I18n.t("new_project"))
        I18n.setLanguage("pt-BR"); assertEquals("Novo projeto", I18n.t("new_project"))
    }
}
