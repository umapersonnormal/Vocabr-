package com.vokanta.app

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.vokanta.app.ui.Icon
import com.vokanta.app.ui.IconDrawable
import com.vokanta.app.ui.Theme
import com.vokanta.app.ui.Ui
import java.text.DateFormat
import java.util.Date

/** First screen: new project, import voicebank, voice library, open project, recent projects. */
class HomeScreen(val act: MainActivity) {
    private val c = act
    val root = Ui.scroll(c, Ui.vertical(c, Ui.dp(c, 20f)) {
        setBackgroundColor(Theme.bg)
        addView(Ui.horizontal(c) {
            addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.MUSIC, Theme.accent, Ui.dp(c, 34f))) }, LinearLayout.LayoutParams(Ui.dp(c, 44f), Ui.dp(c, 44f)))
            addView(Ui.vertical(c) {
                setPadding(Ui.dp(c, 12f), 0, 0, 0)
                addView(Ui.text(c, t("app_name"), 28f, Theme.text, true).apply { typeface = Typeface.create("sans-serif-medium", Typeface.BOLD) })
                addView(Ui.text(c, t("tagline"), 14f, Theme.text2))
            }, Ui.lp(0, Ui.WRAP, 1f))
            addView(Ui.iconButton(c, Icon.SETTINGS, t("settings")) { act.openSettings() })
        }, Ui.lp())
        val cols = if (c.resources.configuration.screenWidthDp >= 600) 4 else 2
        val grid = GridLayout(c).apply { columnCount = cols }
        val cards = listOf(
            Triple(Icon.PLUS, "new_project", { act.newProject() }),
            Triple(Icon.DOWNLOAD, "import_voicebank", { act.pickVoicebankZip() }),
            Triple(Icon.LIBRARY, "library", { act.openLibrary(pick = false) }),
            Triple(Icon.FOLDER, "open_project", { act.showOpenProject() }),
        )
        val screenW = c.resources.displayMetrics.widthPixels - Ui.dp(c, 40f)
        for ((icon, key, action) in cards) {
            val card = Ui.vertical(c, Ui.dp(c, 16f)) {
                background = Theme.button(c, if (key == "new_project") Theme.accent else Theme.panel, Theme.dp(c, 20f))
                val fg = if (key == "new_project") Color.parseColor("#1B1B1F") else Theme.text
                addView(ImageView(c).apply { setImageDrawable(IconDrawable(icon, fg, Ui.dp(c, 30f))) }, LinearLayout.LayoutParams(Ui.dp(c, 36f), Ui.dp(c, 36f)))
                addView(Ui.text(c, t(key), 16f, fg, true).apply { setPadding(0, Ui.dp(c, 12f), 0, Ui.dp(c, 2f)) })
                addView(Ui.text(c, t(key + "_desc"), 12f, if (key == "new_project") Color.parseColor("#3A2420") else Theme.text2))
                setOnClickListener { action() }
                minimumHeight = Ui.dp(c, 132f)
            }
            grid.addView(card, GridLayout.LayoutParams().apply {
                width = screenW / cols - Ui.dp(c, 10f); setMargins(Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f), Ui.dp(c, 5f))
            })
        }
        addView(grid, Ui.lp().apply { topMargin = Ui.dp(c, 20f) })
        addView(Ui.text(c, t("first_steps"), 13f, Theme.text3).apply { setPadding(Ui.dp(c, 4f), Ui.dp(c, 14f), Ui.dp(c, 4f), 0) })
        addView(Ui.section(c, t("recent")))
        val files = act.app.listProjects().take(12)
        if (files.isEmpty()) addView(Ui.text(c, t("no_projects"), 13f, Theme.text3))
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
        for (f in files) {
            addView(Ui.horizontal(c, Ui.dp(c, 12f)) {
                background = Theme.button(c, Theme.panel, Theme.dp(c, 14f))
                addView(ImageView(c).apply { setImageDrawable(IconDrawable(Icon.MUSIC, Theme.accent2, Ui.dp(c, 20f))) })
                addView(Ui.vertical(c) {
                    setPadding(Ui.dp(c, 12f), 0, 0, 0)
                    addView(Ui.text(c, f.name.removeSuffix(".vokanta").removeSuffix(".vocab"), 15f, Theme.text, true))
                    addView(Ui.text(c, df.format(Date(f.lastModified())), 12f, Theme.text3))
                }, Ui.lp(0, Ui.WRAP, 1f))
                setOnClickListener { act.openProjectFile(f) }
                setOnLongClickListener {
                    Ui.confirm(c, t("delete"), f.name, t("delete")) { f.delete(); act.showHome() }; true
                }
            }, Ui.lp().apply { topMargin = Ui.dp(c, 6f) })
        }
        gravity = Gravity.TOP
    })
}
