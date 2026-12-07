package com.vokanta.app

import android.graphics.Typeface
import com.vokanta.app.ui.Icon
import com.vokanta.app.ui.Theme
import com.vokanta.app.ui.Ui

/**
 * Full text of LICENCAS_E_CREDITOS.txt (copied from the project root into the APK at build time): the copyright
 * notices and license texts that the MIT, BSD and Apache licenses of the reused components require to ship with the app.
 */
class LicensesScreen(val act: MainActivity) {
    private val c = act
    val root = Ui.vertical(c) {
        setBackgroundColor(Theme.bg)
        addView(Ui.horizontal(c, Ui.dp(c, 6f)) {
            setBackgroundColor(Theme.panel)
            addView(Ui.iconButton(c, Icon.BACK, t("close")) { act.handleBack() })
            addView(Ui.title(c, t("licenses_credits")), Ui.lp(0, Ui.WRAP, 1f))
        })
        addView(Ui.scroll(c, Ui.vertical(c, Ui.dp(c, 14f)) {
            addView(Ui.text(c, text(), 11f, Theme.text2).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) })
        }), Ui.lp(Ui.MATCH, 0, 1f))
    }

    companion object {
        const val RESOURCE = "/com/vokanta/app/legal/LICENCAS_E_CREDITOS.txt"
        fun text(): String = LicensesScreen::class.java.getResourceAsStream(RESOURCE)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: "LICENCAS_E_CREDITOS.txt"
    }
}
