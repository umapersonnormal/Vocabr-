package com.vokanta.app.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.vokanta.app.t

/** Small helpers to build layouts programmatically (no XML resources: the APK is built without aapt2). */
object Ui {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun dp(c: Context, v: Float) = Theme.dpi(c, v)

    fun vertical(c: Context, pad: Int = 0, block: LinearLayout.() -> Unit = {}) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad); block()
    }

    fun horizontal(c: Context, pad: Int = 0, block: LinearLayout.() -> Unit = {}) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(pad, pad, pad, pad); block()
    }

    fun lp(w: Int = MATCH, h: Int = WRAP, weight: Float = 0f, margin: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(margin, margin, margin, margin) }

    fun text(c: Context, s: CharSequence, size: Float = 14f, color: Int = Theme.text, bold: Boolean = false) = TextView(c).apply {
        text = s; textSize = size; setTextColor(color); if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun title(c: Context, s: String) = text(c, s, 18f, Theme.text, true)
    fun section(c: Context, s: String) = text(c, s.uppercase(), 12f, Theme.text3, true).apply {
        letterSpacing = 0.08f; setPadding(0, dp(c, 14f), 0, dp(c, 6f))
    }

    fun iconButton(c: Context, icon: Icon, desc: String, size: Float = 44f, tint: Int = Theme.text, bg: Int = Color.TRANSPARENT, onClick: (View) -> Unit): ImageButton =
        ImageButton(c).apply {
            setImageDrawable(IconDrawable(icon, tint, dp(c, 22f)))
            background = if (bg == Color.TRANSPARENT) Theme.button(c, Color.TRANSPARENT, Theme.dp(c, size / 2)) else Theme.button(c, bg, Theme.dp(c, size / 2))
            contentDescription = desc
            scaleType = android.widget.ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(c, size), dp(c, size))
            setOnClickListener(onClick)
            setOnLongClickListener { toast(c, desc); true }
        }

    fun button(c: Context, label: String, primary: Boolean = false, icon: Icon? = null, onClick: (View) -> Unit): TextView = TextView(c).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER
        setTextColor(if (primary) Color.parseColor("#1B1B1F") else Theme.text)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = Theme.button(c, if (primary) Theme.accent else Theme.panel2, Theme.dp(c, 12f))
        setPadding(dp(c, 16f), dp(c, 10f), dp(c, 16f), dp(c, 10f))
        minHeight = dp(c, 44f)
        if (icon != null) {
            val d = IconDrawable(icon, if (primary) Color.parseColor("#1B1B1F") else Theme.text, dp(c, 20f)); d.setBounds(0, 0, dp(c, 20f), dp(c, 20f))
            setCompoundDrawables(d, null, null, null); compoundDrawablePadding = dp(c, 8f)
        }
        setOnClickListener(onClick)
    }

    fun chip(c: Context, label: String, onClick: (View) -> Unit) = TextView(c).apply {
        text = label; textSize = 12f; setTextColor(Theme.text)
        background = Theme.button(c, Theme.panel3, Theme.dp(c, 14f))
        setPadding(dp(c, 10f), dp(c, 5f), dp(c, 10f), dp(c, 5f))
        setOnClickListener(onClick)
    }

    fun card(c: Context, block: LinearLayout.() -> Unit) = vertical(c, dp(c, 14f)) {
        background = Theme.rounded(Theme.panel, Theme.dp(c, 16f), Theme.stroke, 1)
        block()
    }

    fun scroll(c: Context, child: View) = ScrollView(c).apply { isFillViewport = true; addView(child) }

    /** Labelled slider. [onChange] gets the value while dragging; [onCommit] when released. */
    fun slider(c: Context, label: String, min: Double, max: Double, value: Double, step: Double = 1.0, fmt: (Double) -> String = { "%.0f".format(it) },
               onChange: (Double) -> Unit, onCommit: () -> Unit = {}): LinearLayout {
        val valueView = text(c, fmt(value), 13f, Theme.text2)
        val steps = Math.round((max - min) / step).toInt()
        val bar = SeekBar(c).apply {
            this.max = steps; progress = Math.round((value.coerceIn(min, max) - min) / step).toInt()
            progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
            thumbTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = min + p * step; valueView.text = fmt(v); onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) { onCommit() }
            })
        }
        return vertical(c) {
            setPadding(0, dp(c, 4f), 0, dp(c, 4f))
            addView(horizontal(c) {
                addView(text(c, label, 13f, Theme.text), lp(0, WRAP, 1f))
                addView(valueView)
            })
            addView(bar, lp())
        }
    }

    fun switch(c: Context, label: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(c).apply {
        text = label; isChecked = checked; setTextColor(Theme.text); textSize = 14f
        thumbTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Theme.accent, Theme.text2))
        trackTintList = android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()), intArrayOf(Theme.accentDark, Theme.panel3))
        setPadding(0, dp(c, 6f), 0, dp(c, 6f))
        setOnCheckedChangeListener { _, b -> onChange(b) }
    }

    fun edit(c: Context, value: String, hint: String = "", numeric: Boolean = false) = EditText(c).apply {
        setText(value); this.hint = hint; setTextColor(Theme.text); setHintTextColor(Theme.text3); textSize = 16f
        background = Theme.rounded(Theme.panel2, Theme.dp(c, 10f), Theme.stroke, 1)
        setPadding(dp(c, 12f), dp(c, 10f), dp(c, 12f), dp(c, 10f))
        inputType = if (numeric) InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL else InputType.TYPE_CLASS_TEXT
        setSingleLine(true)
    }

    fun dialog(c: Context): AlertDialog.Builder = AlertDialog.Builder(c, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    fun prompt(c: Context, title: String, value: String, hint: String = "", numeric: Boolean = false, message: String? = null, onOk: (String) -> Unit) {
        val e = edit(c, value, hint, numeric)
        val box = vertical(c, dp(c, 20f)) {
            if (message != null) addView(text(c, message, 13f, Theme.text2).apply { setPadding(0, 0, 0, dp(c, 8f)) })
            addView(e, lp())
        }
        val d = dialog(c).setTitle(title).setView(box)
            .setPositiveButton(t("ok")) { _, _ -> onOk(e.text.toString()) }
            .setNegativeButton(t("cancel"), null).create()
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        d.show()
        e.requestFocus(); e.selectAll()
    }

    fun confirm(c: Context, title: String, msg: String, yes: String = t("ok"), onYes: () -> Unit) {
        dialog(c).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> onYes() }.setNegativeButton(t("cancel"), null).show()
    }

    fun choose(c: Context, title: String, items: List<String>, checked: Int = -1, onPick: (Int) -> Unit) {
        val b = dialog(c).setTitle(title)
        if (checked >= 0) b.setSingleChoiceItems(items.toTypedArray(), checked) { d, w -> d.dismiss(); onPick(w) }
        else b.setItems(items.toTypedArray()) { _, w -> onPick(w) }
        b.setNegativeButton(t("cancel"), null).show()
    }

    fun toast(c: Context, msg: String) = Toast.makeText(c, msg, Toast.LENGTH_SHORT).show()

    class ProgressDialog(c: Context, title: String, cancellable: Boolean, onCancel: () -> Unit) {
        val bar = ProgressBar(c, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = android.content.res.ColorStateList.valueOf(Theme.accent)
        }
        val label = text(c, "", 13f, Theme.text2)
        val dialog: AlertDialog = dialog(c).setTitle(title).setView(vertical(c, dp(c, 20f)) { addView(bar, lp()); addView(label, lp()) })
            .setCancelable(false)
            .apply { if (cancellable) setNegativeButton(t("cancel")) { _, _ -> onCancel() } }
            .create()
        fun show() = dialog.show()
        fun update(frac: Float, msg: String) { bar.progress = (frac * 1000).toInt().coerceIn(0, 1000); label.text = msg }
        fun dismiss() = try { dialog.dismiss() } catch (e: Exception) {}
    }

    fun frame(c: Context) = FrameLayout(c)
}
