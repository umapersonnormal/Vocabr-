package com.vocabr.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.vocabr.app.EditorController
import com.vocabr.app.t
import com.vocabr.core.project.Curve
import com.vocabr.core.project.Note

/** Lane under the piano roll to draw curves (pitch deviation, dynamics) or per-note values (velocity, volume, modulation). */
@SuppressLint("ViewConstructor")
class ExpressionLaneView(context: Context, val ctl: EditorController, val vp: Viewport, val keysW: Float) : View(context) {
    enum class Kind(val key: String, val min: Double, val max: Double, val def: Double, val unit: String) {
        PITD("lane_pitd", -200.0, 200.0, 0.0, "c"), DYN("lane_dyn", -24.0, 12.0, 0.0, "dB"),
        VEL("lane_vel", 0.0, 200.0, 100.0, ""), VOL("lane_vol", 0.0, 200.0, 100.0, "%"), MOD("lane_mod", 0.0, 100.0, 0.0, "%")
    }
    var kind = Kind.PITD
        set(v) { field = v; invalidate() }
    var eraser = false
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * d; color = Theme.text3 }
    private val path = Path()

    init { vp.listeners.add { invalidate() } }

    private fun xOf(tick: Float) = keysW + (tick - vp.scrollTick) / vp.tickPerPx
    private fun tickAt(x: Float) = (x - keysW) * vp.tickPerPx + vp.scrollTick
    private fun yOf(v: Double) = (height - 6 * d - ((v - kind.min) / (kind.max - kind.min)) * (height - 12 * d)).toFloat()
    private fun valueAt(y: Float) = (kind.min + (height - 6 * d - y) / (height - 12 * d) * (kind.max - kind.min)).coerceIn(kind.min, kind.max)

    private fun curve(): Curve? = when (kind) { Kind.PITD -> ctl.project.pitd; Kind.DYN -> ctl.project.dyn; else -> null }
    private fun noteValue(n: Note) = when (kind) { Kind.VEL -> n.velocity; Kind.VOL -> n.volume; Kind.MOD -> n.modulation; else -> 0.0 }
    private fun setNoteValue(n: Note, v: Double) { when (kind) { Kind.VEL -> n.velocity = v; Kind.VOL -> n.volume = v; Kind.MOD -> n.modulation = v; else -> {} } }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Theme.panel)
        p.color = Theme.stroke; c.drawRect(0f, 0f, w, 1f, p)
        p.color = Theme.panel2; c.drawRect(0f, 0f, keysW, h, p)
        txt.color = Theme.text2
        c.drawText(t(kind.key), 6 * d, 14 * d, txt)
        txt.color = Theme.text3
        c.drawText("${kind.max.toInt()}${kind.unit}", 6 * d, 28 * d, txt)
        c.drawText("${kind.min.toInt()}${kind.unit}", 6 * d, h - 6 * d, txt)
        c.save(); c.clipRect(keysW, 1f, w, h)
        // default line
        p.color = Theme.grid; c.drawRect(keysW, yOf(kind.def), w, yOf(kind.def) + 1, p)
        val cv = curve()
        if (cv != null) {
            path.reset()
            val t0 = tickAt(keysW).toInt() / 5 * 5; val t1 = tickAt(w).toInt()
            var tk = t0; var first = true
            val step = maxOf(5, (vp.tickPerPx * 2 / 5).toInt() * 5)
            while (tk <= t1) {
                val x = xOf(tk.toFloat()); val y = yOf(cv.sample(tk.toDouble()))
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                tk += step
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Theme.accent2; c.drawPath(path, p); p.style = Paint.Style.FILL
        } else {
            for (n in ctl.project.notes) {
                val x0 = xOf(n.position.toFloat()); val x1 = xOf(n.end.toFloat())
                if (x1 < keysW || x0 > w) continue
                val y = yOf(noteValue(n))
                p.color = if (n.id in ctl.selection) Theme.accent else Theme.withAlpha(Theme.accent, 150)
                c.drawRect(x0 + 1, y, x0 + maxOf(3 * d, minOf(10 * d, x1 - x0 - 2)), h, p)
                c.drawRect(x0 + 1, y, x1 - 1, y + 2 * d, p)
            }
        }
        c.restore()
    }

    private var lastTick = 0; private var lastVal = 0.0; private var editing = false

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.x < keysW && e.actionMasked == MotionEvent.ACTION_DOWN) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                ctl.beginEdit(); editing = true
                lastTick = tickAt(e.x).toInt(); lastVal = valueAt(e.y)
                apply(lastTick, lastVal, lastTick, lastVal)
            }
            MotionEvent.ACTION_MOVE -> if (editing) {
                val tk = tickAt(e.x).toInt(); val v = valueAt(e.y)
                apply(lastTick, lastVal, tk, v); lastTick = tk; lastVal = v
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (editing) { editing = false; ctl.commit() }
        }
        return true
    }

    private fun apply(t0: Int, v0: Double, t1: Int, v1: Double) {
        val cv = curve()
        if (cv != null) {
            if (eraser) cv.reset(minOf(t0, t1) - 5, maxOf(t0, t1) + 5) else cv.set(t0, v0, t1, v1)
        } else {
            val a = minOf(t0, t1); val b = maxOf(t0, t1)
            for (n in ctl.project.notes) if (n.end > a && n.position <= b) {
                val v = if (eraser) kind.def else if (b == a) v1 else v0 + (v1 - v0) * ((n.position + n.duration / 2).coerceIn(a, b) - t0).toDouble() / (t1 - t0).let { if (it == 0) 1 else it }
                setNoteValue(n, Math.round(v.coerceIn(kind.min, kind.max)).toDouble())
            }
        }
        invalidate()
        ctl.listeners.forEach { it.onSelectionChanged() }
    }
}
