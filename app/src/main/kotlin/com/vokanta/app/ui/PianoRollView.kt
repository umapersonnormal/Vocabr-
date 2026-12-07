package com.vokanta.app.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import com.vokanta.app.EditorController
import com.vokanta.core.music.MusicMath
import com.vokanta.core.music.TimeAxis
import com.vokanta.core.project.Note
import com.vokanta.core.render.RPhoneme

/**
 * Touch piano roll. Pen tool: tap empty space to create a note (drag to set its length), drag a note to move it,
 * drag its right edge to resize, double-tap to edit the lyric, long-press for the context menu.
 * Select tool: drag a rectangle to select several notes. Pan tool: drag to scroll.
 * Two fingers: pinch to zoom (horizontally and vertically) and drag to scroll, in every tool.
 */
@SuppressLint("ViewConstructor")
class PianoRollView(context: Context, val ctl: EditorController, val vp: Viewport) : View(context) {
    enum class Tool { PEN, SELECT, PAN, PITCH_POINTS, PITCH_DRAW }
    var tool = Tool.PEN
    var quantize = 240
    var showPitch = true

    var onEditLyric: ((Note) -> Unit)? = null
    var onNoteMenu: ((Note, Float, Float) -> Unit)? = null
    var onPhonemeTap: ((RPhoneme) -> Unit)? = null
    var onPreview: ((Note) -> Unit)? = null

    private val d = resources.displayMetrics.density
    val keysW = 52 * d
    val rulerH = 26 * d
    val phonemeH = 24 * d
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12 * d; color = Theme.text }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10 * d; color = Theme.text2 }
    private val lyricPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * d; color = Color.parseColor("#1B1B1F"); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private val rect = RectF()
    private val path = Path()

    init {
        vp.keyH = 30 * d
        vp.tickPerPx = 8f / d
        vp.scrollY = (Viewport.MAX_TONE - 76) * vp.keyH
        vp.listeners.add { invalidate() }
        isFocusable = true
    }

    // ---------- coordinates ----------
    fun xOf(tick: Float) = keysW + (tick - vp.scrollTick) / vp.tickPerPx
    fun tickAt(x: Float) = (x - keysW) * vp.tickPerPx + vp.scrollTick
    fun yOf(tone: Int) = rulerH + (Viewport.MAX_TONE - tone) * vp.keyH - vp.scrollY
    fun toneAt(y: Float) = Viewport.MAX_TONE - Math.floor(((y - rulerH + vp.scrollY) / vp.keyH).toDouble()).toInt()
    private val gridBottom get() = height - phonemeH

    private fun clampScroll() {
        val maxY = (Viewport.MAX_TONE - Viewport.MIN_TONE + 1) * vp.keyH - (gridBottom - rulerH)
        vp.scrollY = vp.scrollY.coerceIn(0f, maxOf(0f, maxY))
        vp.scrollTick = vp.scrollTick.coerceAtLeast(-240f)
        vp.tickPerPx = vp.tickPerPx.coerceIn(0.4f, 40f)
        vp.keyH = vp.keyH.coerceIn(12 * d, 80 * d)
    }

    fun snap(tick: Float): Int = if (quantize <= 1) tick.toInt() else (Math.floor(tick.toDouble() / quantize) * quantize).toInt()
    private fun snapRound(tick: Float): Int = if (quantize <= 1) Math.round(tick) else (Math.round(tick / quantize) * quantize)

    fun scrollToTick(tick: Int) {
        val w = width - keysW
        val x = xOf(tick.toFloat())
        if (x < keysW + w * 0.1f || x > keysW + w * 0.85f) { vp.scrollTick = tick - w * 0.15f * vp.tickPerPx; clampScroll(); vp.changed() }
    }

    fun zoomToFit() {
        val notes = ctl.project.tracks.flatMap { it.notes }
        if (notes.isEmpty() || width == 0) return
        val s = notes.minOf { it.position }; val e = notes.maxOf { it.end }
        vp.tickPerPx = ((e - s + 480).toFloat() / (width - keysW)).coerceIn(0.4f, 40f)
        vp.scrollTick = s - 120f
        val lo = notes.minOf { it.tone }; val hi = notes.maxOf { it.tone }
        vp.keyH = ((gridBottom - rulerH) / (hi - lo + 6f)).coerceIn(14 * d, 44 * d)
        vp.scrollY = (Viewport.MAX_TONE - hi - 3) * vp.keyH
        clampScroll(); vp.changed()
    }

    // ---------- drawing ----------
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.drawColor(Theme.bg)
        val axis = TimeAxis(ctl.project.bpm)
        // rows
        c.save(); c.clipRect(keysW, rulerH, w, gridBottom)
        val topTone = toneAt(rulerH); val botTone = toneAt(gridBottom - 1)
        for (tone in botTone..topTone) {
            val y = yOf(tone)
            p.color = if (MusicMath.isBlackKey(tone)) Theme.rowBlack else Theme.rowWhite
            c.drawRect(keysW, y, w, y + vp.keyH, p)
            if (tone % 12 == 0) { p.color = Theme.grid; c.drawRect(keysW, y + vp.keyH - 1, w, y + vp.keyH, p) }
        }
        // vertical grid
        val beat = 480 * 4 / ctl.project.beatUnit
        val bar = ctl.project.ticksPerBar
        val sub = when { vp.tickPerPx < 1.5f -> 60; vp.tickPerPx < 3f -> 120; vp.tickPerPx < 8f -> 240; else -> beat }.coerceAtMost(beat)
        var t = (Math.floor(tickAt(keysW) / sub.toDouble()) * sub).toInt()
        val tEnd = tickAt(w)
        while (t <= tEnd) {
            val x = xOf(t.toFloat())
            p.color = when { t % bar == 0 -> Theme.gridBar; t % beat == 0 -> Theme.grid; else -> Theme.withAlpha(Theme.grid, 120) }
            c.drawRect(x, rulerH, x + (if (t % bar == 0) 1.5f * d else 1f), gridBottom, p)
            t += sub
        }
        // notes of the other tracks (ghosts, in their track colour)
        for (other in ctl.project.tracks) {
            if (other.id == ctl.track.id) continue
            val col = Palette.color(other.color)
            for (n in other.notes) {
                val x0 = xOf(n.position.toFloat()); val x1 = xOf(n.end.toFloat())
                if (x1 < keysW || x0 > w) continue
                val y = yOf(n.tone)
                if (y + vp.keyH < rulerH || y > gridBottom) continue
                rect.set(x0 + 1, y + 2, x1 - 1, y + vp.keyH - 2)
                p.style = Paint.Style.FILL; p.color = Theme.withAlpha(col, if (other.mute) 25 else 55)
                c.drawRoundRect(rect, 5 * d, 5 * d, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = Theme.withAlpha(col, if (other.mute) 60 else 140)
                c.drawRoundRect(rect, 5 * d, 5 * d, p)
                p.style = Paint.Style.FILL
            }
        }
        val trackColor = Palette.color(ctl.track.color)
        // notes
        val plan = ctl.plan
        val missingNotes = plan?.missing?.map { it.note.id }?.toSet() ?: emptySet()
        for (n in ctl.notes) {
            val x0 = xOf(n.position.toFloat()); val x1 = xOf(n.end.toFloat())
            if (x1 < keysW || x0 > w) continue
            val y = yOf(n.tone)
            if (y + vp.keyH < rulerH || y > gridBottom) continue
            val sel = n.id in ctl.selection
            rect.set(x0 + 1, y + 1, x1 - 1, y + vp.keyH - 1)
            p.style = Paint.Style.FILL
            p.color = if (sel) blend(trackColor, Color.WHITE, 0.45f) else trackColor
            c.drawRoundRect(rect, 5 * d, 5 * d, p)
            if (sel) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Color.WHITE; c.drawRoundRect(rect, 5 * d, 5 * d, p) }
            if (n.id in missingNotes) { p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Theme.error; c.drawRoundRect(rect, 5 * d, 5 * d, p) }
            p.style = Paint.Style.FILL
            // resize handle
            if (rect.width() > 24 * d) { p.color = Theme.withAlpha(Color.BLACK, 50); c.drawRect(rect.right - 6 * d, rect.top + 4 * d, rect.right - 4 * d, rect.bottom - 4 * d, p) }
            if (n.vibrato.enabled) { p.color = Theme.withAlpha(Color.BLACK, 70); val vx = x0 + (x1 - x0) * (1 - n.vibrato.length / 100.0).toFloat(); c.drawRect(vx, rect.bottom - 3 * d, rect.right - 2, rect.bottom - 1, p) }
            c.save(); c.clipRect(rect)
            lyricPaint.textSize = minOf(13 * d, vp.keyH * 0.55f)
            c.drawText(n.lyric, rect.left + 5 * d, rect.centerY() + lyricPaint.textSize * 0.36f, lyricPaint)
            c.restore()
        }
        // pitch curve
        val pc = ctl.pitchCurve
        val pitchTool = tool == Tool.PITCH_POINTS || tool == Tool.PITCH_DRAW
        if ((showPitch || pitchTool) && pc != null && ctl.notes.isNotEmpty()) {
            path.reset()
            var started = false
            val startTick = ctl.pitchCurveStart
            val i0 = ((tickAt(keysW) - startTick) / 5).toInt().coerceAtLeast(0)
            val i1 = ((tickAt(w) - startTick) / 5).toInt().coerceAtMost(pc.size - 1)
            val notes = ctl.notes
            // notes are sorted by position: walk them with the curve instead of scanning all notes per point
            var ni = 0
            var maxEnd = Int.MIN_VALUE
            for (i in i0..i1) {
                val tick = startTick + i * 5
                while (ni < notes.size && notes[ni].position - 60 <= tick) { maxEnd = maxOf(maxEnd, notes[ni].end); ni++ }
                val inNote = tick < maxEnd
                if (!inNote) { started = false; continue }
                val x = xOf(tick.toFloat())
                val y = rulerH + (Viewport.MAX_TONE + 0.5f - pc[i] / 100f) * vp.keyH - vp.scrollY
                if (!started) { path.moveTo(x, y); started = true } else path.lineTo(x, y)
            }
            p.style = Paint.Style.STROKE; p.strokeWidth = (if (pitchTool) 2.6f else 1.6f) * d; p.color = Theme.withAlpha(Theme.accent2, if (pitchTool) 255 else 210)
            c.drawPath(path, p); p.style = Paint.Style.FILL
        }
        if (tool == Tool.PITCH_POINTS) {
            for (h in pitchHandles()) {
                val x = xOf(h.tick); val y = yOfToneF(h.tone)
                p.style = Paint.Style.FILL; p.color = if (h.auto) Theme.bg else Theme.accent2
                c.drawCircle(x, y, 5.5f * d, p)
                p.style = Paint.Style.STROKE; p.strokeWidth = 2f * d; p.color = if (h === dragHandle) Color.WHITE else Theme.accent2
                c.drawCircle(x, y, 5.5f * d, p); p.style = Paint.Style.FILL
            }
        }
        if (drawPath.size > 1) {
            path.reset(); path.moveTo(drawPath[0], drawPath[1])
            var k = 2; while (k + 1 < drawPath.size) { path.lineTo(drawPath[k], drawPath[k + 1]); k += 2 }
            p.style = Paint.Style.STROKE; p.strokeWidth = 2.4f * d; p.color = Color.WHITE; c.drawPath(path, p); p.style = Paint.Style.FILL
        }
        // rubber band
        if (mode == Mode.RUBBER) {
            rect.set(minOf(downX, lastX), minOf(downY, lastY), maxOf(downX, lastX), maxOf(downY, lastY))
            p.color = Theme.withAlpha(Theme.accent2, 50); c.drawRect(rect, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1 * d; p.color = Theme.accent2; c.drawRect(rect, p); p.style = Paint.Style.FILL
        }
        c.restore()
        // phoneme lane
        p.color = Theme.panel; c.drawRect(keysW, gridBottom, w, h, p)
        p.color = Theme.stroke; c.drawRect(keysW, gridBottom, w, gridBottom + 1, p)
        if (plan != null) {
            c.save(); c.clipRect(keysW, gridBottom, w, h)
            for (ph in plan.phonemes) {
                val x = xOf(ph.position.toFloat())
                if (x > w || xOf(ph.end.toFloat()) < keysW) continue
                if (!ph.hasError && ph.preutter > 0) {
                    val xp = xOf(axis.msPosToNonExactTickPos(ph.positionMs - ph.preutter).toFloat())
                    val xo = xOf(axis.msPosToNonExactTickPos(ph.positionMs - ph.preutter + maxOf(0.0, ph.overlap)).toFloat())
                    p.color = Theme.withAlpha(Theme.accent2, 60); c.drawRect(xp, gridBottom + 2, x, h - 2, p)
                    p.color = Theme.withAlpha(Theme.ok, 70); c.drawRect(xp, gridBottom + 2, minOf(xo, x), h - 2, p)
                }
                p.color = if (ph.hasError) Theme.error else Theme.accent2
                c.drawRect(x, gridBottom + 2, x + 2 * d, h - 2, p)
                small.color = if (ph.hasError) Theme.error else Theme.text
                c.drawText(ph.phoneme, x + 4 * d, gridBottom + phonemeH * 0.68f, small)
            }
            c.restore()
        }
        // ruler
        p.color = Theme.panel; c.drawRect(0f, 0f, w, rulerH, p)
        p.color = Theme.stroke; c.drawRect(0f, rulerH - 1, w, rulerH, p)
        c.save(); c.clipRect(keysW, 0f, w, rulerH)
        var bt = (Math.floor(tickAt(keysW) / bar.toDouble()) * bar).toInt()
        while (bt <= tEnd) {
            val x = xOf(bt.toFloat())
            p.color = Theme.text3; c.drawRect(x, rulerH * 0.45f, x + 1, rulerH, p)
            small.color = Theme.text2
            c.drawText("${bt / bar + 1}", x + 4 * d, rulerH * 0.7f, small)
            bt += bar
        }
        c.restore()
        // keys
        p.color = Theme.panel; c.drawRect(0f, rulerH, keysW, h, p)
        c.save(); c.clipRect(0f, rulerH, keysW, gridBottom)
        for (tone in botTone..topTone) {
            val y = yOf(tone)
            val black = MusicMath.isBlackKey(tone)
            p.color = if (black) Theme.keyBlack else Theme.keyWhite
            rect.set(0f, y + 0.5f, if (black) keysW * 0.68f else keysW - 1, y + vp.keyH - 0.5f)
            c.drawRoundRect(rect, 3 * d, 3 * d, p)
            if (tone % 12 == 0 || vp.keyH > 22 * d && !black) {
                small.color = if (black) Theme.text2 else Color.parseColor("#3A3D47")
                c.drawText(MusicMath.toneName(tone), keysW * 0.36f, y + vp.keyH * 0.7f, small)
            }
            if (tone == pressedKey) { p.color = Theme.withAlpha(Theme.accent, 140); c.drawRect(rect, p) }
        }
        c.restore()
        p.color = Theme.panel2; c.drawRect(0f, 0f, keysW, rulerH, p)
        // playhead
        val ph = ctl.player.positionMs()?.let { axis.msPosToNonExactTickPos(it).toFloat() } ?: ctl.playheadTick.toFloat()
        val px = xOf(ph)
        if (px >= keysW && px <= w) {
            p.color = Theme.accent; c.drawRect(px - 1 * d, 0f, px + 1 * d, h, p)
            path.reset(); path.moveTo(px - 6 * d, 0f); path.lineTo(px + 6 * d, 0f); path.lineTo(px, 8 * d); path.close(); c.drawPath(path, p)
        }
        if (ctl.player.playing) {
            if (px > w - 40 * d || px < keysW) { vp.scrollTick = ph - (width - keysW) * 0.1f * vp.tickPerPx; vp.changed() }
            postInvalidateOnAnimation()
        }
    }

    private fun blend(a: Int, b: Int, f: Float): Int = Color.rgb(
        (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt())

    // ---------- touch ----------
    private enum class Mode { NONE, CREATE, MOVE, RESIZE, RUBBER, PAN, SEEK, KEYS, MULTI, PHONEME, PPOINT, PDRAW, PTAP }
    private var mode = Mode.NONE
    private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
    private var downTime = 0L
    private var target: Note? = null
    private var moved = false
    private var editStarted = false
    private var origin = HashMap<Long, IntArray>()
    private var lastTapNote = -1L; private var lastTapTime = 0L
    private var pressedKey = -1
    private val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var longPressPosted = false
    private val longPress = Runnable {
        val n = target
        if (!moved && n != null && (mode == Mode.MOVE || mode == Mode.RESIZE)) { mode = Mode.NONE; onNoteMenu?.invoke(n, downX, downY) }
    }
    private var focusX = 0f; private var focusY = 0f

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(det: ScaleGestureDetector): Boolean {
            val fx = det.focusX; val fy = det.focusY
            val sx = if (det.previousSpanX > 20 * d) det.currentSpanX / det.previousSpanX else 1f
            val sy = if (det.previousSpanY > 20 * d) det.currentSpanY / det.previousSpanY else 1f
            val tickAtF = tickAt(fx)
            vp.tickPerPx = (vp.tickPerPx / sx).coerceIn(0.4f, 40f)
            vp.scrollTick = tickAtF - (fx - keysW) * vp.tickPerPx
            val toneF = (fy - rulerH + vp.scrollY) / vp.keyH
            vp.keyH = (vp.keyH * sy).coerceIn(12 * d, 80 * d)
            vp.scrollY = toneF * vp.keyH - (fy - rulerH)
            clampScroll(); vp.changed()
            return true
        }
    })

    fun hitNote(x: Float, y: Float): Note? {
        val tick = tickAt(x); val tone = toneAt(y)
        return ctl.notes.lastOrNull { it.tone == tone && tick >= it.position && tick < it.end }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        scale.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y; downTime = System.currentTimeMillis()
                moved = false; editStarted = false; target = null; origin.clear()
                mode = when {
                    e.y < rulerH -> Mode.SEEK
                    e.x < keysW -> Mode.KEYS
                    e.y > gridBottom -> Mode.PHONEME
                    ctl.track.isAudio -> Mode.PAN
                    tool == Tool.PITCH_POINTS -> startPitchPoint(e.x, e.y)
                    tool == Tool.PITCH_DRAW -> startPitchDraw(e.x, e.y)
                    else -> startGrid(e.x, e.y)
                }
                if (mode == Mode.SEEK) seek(e.x)
                if (mode == Mode.KEYS) { pressedKey = toneAt(e.y); invalidate() }
                if (mode == Mode.MOVE || mode == Mode.RESIZE) { postDelayed(longPress, 550); longPressPosted = true }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (mode == Mode.CREATE || mode == Mode.MOVE || mode == Mode.RESIZE || mode == Mode.PPOINT || mode == Mode.PDRAW) { drawPath.clear(); dragHandle = null; finishEdit() }
                cancelLongPress2()
                mode = Mode.MULTI
                focusX = avgX(e); focusY = avgY(e)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && (Math.abs(e.x - downX) > slop || Math.abs(e.y - downY) > slop)) { moved = true; cancelLongPress2() }
                when (mode) {
                    Mode.MULTI -> if (e.pointerCount >= 2) {
                        val fx = avgX(e); val fy = avgY(e)
                        vp.scrollTick -= (fx - focusX) * vp.tickPerPx; vp.scrollY -= (fy - focusY)
                        focusX = fx; focusY = fy; clampScroll(); vp.changed()
                    }
                    Mode.PAN, Mode.KEYS -> if (moved) {
                        if (mode == Mode.PAN) vp.scrollTick -= (e.x - lastX) * vp.tickPerPx
                        vp.scrollY -= (e.y - lastY); pressedKey = -1; clampScroll(); vp.changed()
                    }
                    Mode.SEEK -> seek(e.x)
                    Mode.MOVE -> if (moved) dragMove(e.x, e.y)
                    Mode.RESIZE -> if (moved) dragResize(e.x)
                    Mode.CREATE -> dragResize(e.x)
                    Mode.RUBBER -> { lastX = e.x; lastY = e.y; invalidate() }
                    Mode.PPOINT -> if (moved) movePitchPoint(e.x, e.y)
                    Mode.PDRAW -> drawPitch(e.x, e.y)
                    else -> {}
                }
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // keep MULTI until all fingers are up; re-anchor focus
                val idx = e.actionIndex
                var sx = 0f; var sy = 0f; var n = 0
                for (i in 0 until e.pointerCount) if (i != idx) { sx += e.getX(i); sy += e.getY(i); n++ }
                if (n > 0) { focusX = sx / n; focusY = sy / n }
            }
            MotionEvent.ACTION_UP -> {
                cancelLongPress2()
                when (mode) {
                    Mode.CREATE -> { finishEdit(); target?.let { onPreview?.invoke(it) } }
                    Mode.MOVE, Mode.RESIZE -> {
                        val n = target
                        if (moved) { finishEdit(); if (mode == Mode.MOVE && n != null) onPreview?.invoke(n) }
                        else if (n != null) {
                            val now = System.currentTimeMillis()
                            if (lastTapNote == n.id && now - lastTapTime < 350) { lastTapNote = -1; onEditLyric?.invoke(n) }
                            else { lastTapNote = n.id; lastTapTime = now }
                        }
                    }
                    Mode.RUBBER -> {
                        if (!moved) ctl.clearSelection()
                        else {
                            val t0 = tickAt(minOf(downX, lastX)); val t1 = tickAt(maxOf(downX, lastX))
                            val hi = toneAt(minOf(downY, lastY)); val lo = toneAt(maxOf(downY, lastY))
                            ctl.select(ctl.notes.filter { it.end > t0 && it.position < t1 && it.tone in lo..hi }.map { it.id }, add = true)
                        }
                    }
                    Mode.PAN -> if (!moved && tool == Tool.PEN) ctl.clearSelection()
                    Mode.KEYS -> { if (!moved) previewKey(pressedKey); pressedKey = -1 }
                    Mode.PHONEME -> if (!moved) phonemeAt(e.x)?.let { onPhonemeTap?.invoke(it) }
                    Mode.PPOINT, Mode.PDRAW, Mode.PTAP -> endPitch(e.x, e.y)
                    else -> {}
                }
                mode = Mode.NONE; invalidate()
            }
            MotionEvent.ACTION_CANCEL -> { cancelLongPress2(); if (editStarted) finishEdit(); mode = Mode.NONE; pressedKey = -1; invalidate() }
        }
        return true
    }

    private fun cancelLongPress2() { if (longPressPosted) { removeCallbacks(longPress); longPressPosted = false } }
    private fun avgX(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getX(i); return s / e.pointerCount }
    private fun avgY(e: MotionEvent): Float { var s = 0f; for (i in 0 until e.pointerCount) s += e.getY(i); return s / e.pointerCount }

    private fun seek(x: Float) {
        ctl.playheadTick = maxOf(0, snapRound(tickAt(x)))
        if (ctl.player.playing) ctl.stop()
        invalidate()
    }

    private fun startGrid(x: Float, y: Float): Mode {
        if (tool == Tool.PAN || ctl.track.isAudio) return Mode.PAN
        val n = hitNote(x, y)
        if (n != null) {
            target = n
            if (n.id !in ctl.selection) ctl.select(listOf(n.id), add = tool == Tool.SELECT)
            val x1 = xOf(n.end.toFloat()); val x0 = xOf(n.position.toFloat())
            val handle = maxOf(14 * d, minOf(28 * d, (x1 - x0) * 0.3f))
            for (s in ctl.selectedNotes()) origin[s.id] = intArrayOf(s.position, s.tone, s.duration)
            return if (x > x1 - handle && x1 - x0 > 20 * d) Mode.RESIZE else Mode.MOVE
        }
        if (tool == Tool.SELECT) return Mode.RUBBER
        // PEN on empty: create
        val tick = snap(tickAt(x))
        if (tick < 0) return Mode.PAN
        val tone = toneAt(y).coerceIn(Viewport.MIN_TONE, Viewport.MAX_TONE)
        ctl.beginEdit(); editStarted = true
        val len = if (quantize <= 1) 480 else maxOf(quantize, 480)
        val prevLyric = com.vokanta.app.AppState.get(context).defaultLyric
        val note = ctl.addNote(tick, len, tone, prevLyric)
        target = note
        origin[note.id] = intArrayOf(note.position, note.tone, note.duration)
        ctl.select(listOf(note.id))
        invalidate()
        return Mode.CREATE
    }

    private fun dragMove(x: Float, y: Float) {
        val n = target ?: return
        if (!editStarted) { ctl.beginEdit(); editStarted = true }
        val o = origin[n.id] ?: return
        val dTick = snapRound(tickAt(x) - tickAt(downX) + o[0]) - o[0]
        val dTone = toneAt(y) - toneAt(downY)
        val minPos = origin.values.minOf { it[0] }
        val dt = maxOf(dTick, -minPos)
        for (s in ctl.selectedNotes()) {
            val so = origin[s.id] ?: continue
            s.position = so[0] + dt
            s.tone = (so[1] + dTone).coerceIn(Viewport.MIN_TONE, Viewport.MAX_TONE)
        }
        invalidate()
    }

    private fun dragResize(x: Float) {
        val n = target ?: return
        if (!editStarted) { ctl.beginEdit(); editStarted = true }
        val o = origin[n.id] ?: return
        val minLen = if (quantize <= 1) 15 else quantize
        val newEnd = maxOf(o[0] + minLen, snapRound(tickAt(x)).let { if (mode == Mode.CREATE) maxOf(it, o[0] + o[2]) else it })
        val delta = newEnd - (o[0] + o[2])
        for (s in ctl.selectedNotes()) {
            val so = origin[s.id] ?: continue
            s.duration = maxOf(minLen, so[2] + delta)
        }
        invalidate()
    }

    private fun finishEdit() {
        if (editStarted) { ctl.commit(); editStarted = false }
    }

    // ---------- pitch editing (OpenUtau-style pitch points + freehand pitch deviation) ----------
    class PitchHandle(val note: Note, val index: Int, val tick: Float, val tone: Float, val auto: Boolean)
    private var dragHandle: PitchHandle? = null
    private val drawPath = ArrayList<Float>()
    private var drawBase: com.vokanta.core.project.Curve? = null
    private var lastDrawTick = 0; private var lastDrawDev = 0.0
    private var lastPitchTapTime = 0L; private var lastPitchTapX = 0f; private var lastPitchTapY = 0f

    fun yOfToneF(tone: Float) = rulerH + (Viewport.MAX_TONE + 0.5f - tone) * vp.keyH - vp.scrollY
    fun toneFAt(y: Float) = Viewport.MAX_TONE + 0.5f - (y - rulerH + vp.scrollY) / vp.keyH

    private fun prevAdjacent(n: Note): Note? {
        val notes = ctl.notes
        val i = notes.indexOf(n)
        return notes.getOrNull(i - 1)?.takeIf { it.end >= n.position - 1 }
    }

    private fun pitchHandles(): List<PitchHandle> {
        val axis = TimeAxis(ctl.project.bpm)
        val out = ArrayList<PitchHandle>()
        val notes = ctl.notes
        val t0 = tickAt(keysW) - 960; val t1 = tickAt(width.toFloat()) + 960
        for ((i, n) in notes.withIndex()) {
            if (n.end < t0 || n.position > t1) continue  // off screen
            val auto = n.pitchAuto || n.pitchPoints.isEmpty()
            val prev = notes.getOrNull(i - 1)?.takeIf { it.end >= n.position - 1 }
            val pts = com.vokanta.core.render.RenderEngine.pitchPointsOf(n, prev)
            val startMs = axis.tickPosToMsPos(n.position)
            pts.forEachIndexed { i, pp -> out.add(PitchHandle(n, i, axis.msPosToNonExactTickPos(startMs + pp.x).toFloat(), n.tone + (pp.y / 10).toFloat(), auto)) }
        }
        return out
    }

    /** Turns automatic portamento points into editable points of the note. */
    private fun materialize(n: Note) {
        if (!n.pitchAuto && n.pitchPoints.isNotEmpty()) return
        val pts = com.vokanta.core.render.RenderEngine.pitchPointsOf(n, prevAdjacent(n)).map { it.copy() }
        n.pitchPoints.clear()
        if (pts.isEmpty()) {
            n.pitchPoints.add(com.vokanta.core.project.PitchPoint(0.0, 0.0))
            val durMs = TimeAxis(ctl.project.bpm).let { it.tickPosToMsPos(n.end) - it.tickPosToMsPos(n.position) }
            n.pitchPoints.add(com.vokanta.core.project.PitchPoint(durMs, 0.0))
        } else n.pitchPoints.addAll(pts)
        n.pitchAuto = false
    }

    private fun hitHandle(x: Float, y: Float): PitchHandle? =
        pitchHandles().filter { Math.hypot((xOf(it.tick) - x).toDouble(), (yOfToneF(it.tone) - y).toDouble()) < 18 * d }
            .minByOrNull { Math.hypot((xOf(it.tick) - x).toDouble(), (yOfToneF(it.tone) - y).toDouble()) }

    private fun startPitchPoint(x: Float, y: Float): Mode {
        val now = System.currentTimeMillis()
        val doubleTap = now - lastPitchTapTime < 350 && Math.abs(x - lastPitchTapX) < 30 * d && Math.abs(y - lastPitchTapY) < 30 * d
        lastPitchTapTime = now; lastPitchTapX = x; lastPitchTapY = y
        val h = hitHandle(x, y)
        if (h != null && doubleTap) { deletePoint(h); lastPitchTapTime = 0; return Mode.NONE }
        if (h != null) {
            ctl.beginEdit(); editStarted = true
            val auto = h.auto
            materialize(h.note)
            dragHandle = if (auto) pitchHandles().firstOrNull { it.note === h.note && it.index == h.index } else h
            return Mode.PPOINT
        }
        if (doubleTap) { addPoint(x, y); lastPitchTapTime = 0; return Mode.NONE }
        return Mode.PTAP
    }

    private fun addPoint(x: Float, y: Float) {
        val tick = tickAt(x)
        val n = ctl.notes.firstOrNull { tick >= it.position && tick < it.end }
            ?: ctl.notes.minByOrNull { minOf(Math.abs(it.position - tick), Math.abs(it.end - tick)) } ?: return
        ctl.beginEdit()
        materialize(n)
        val axis = TimeAxis(ctl.project.bpm)
        val ms = axis.tickPosToMsPos(tick.toDouble()) - axis.tickPosToMsPos(n.position)
        val pp = com.vokanta.core.project.PitchPoint(ms, ((toneFAt(y) - n.tone) * 10).toDouble())
        val idx = n.pitchPoints.indexOfFirst { it.x > ms }.let { if (it < 0) n.pitchPoints.size else it }
        n.pitchPoints.add(idx, pp)
        ctl.commit(); invalidate()
    }

    private fun deletePoint(h: PitchHandle) {
        ctl.beginEdit()
        materialize(h.note)
        if (h.index in h.note.pitchPoints.indices) h.note.pitchPoints.removeAt(h.index)
        if (h.note.pitchPoints.size < 2) { h.note.pitchPoints.clear(); h.note.pitchAuto = true }
        ctl.commit(); invalidate()
    }

    private fun movePitchPoint(x: Float, y: Float) {
        val h = dragHandle ?: return
        val n = h.note
        val pts = n.pitchPoints
        if (h.index !in pts.indices) return
        val axis = TimeAxis(ctl.project.bpm)
        var ms = axis.tickPosToMsPos(tickAt(x).toDouble()) - axis.tickPosToMsPos(n.position)
        pts.getOrNull(h.index - 1)?.let { ms = maxOf(ms, it.x) }
        pts.getOrNull(h.index + 1)?.let { ms = minOf(ms, it.x) }
        pts[h.index].x = ms
        pts[h.index].y = Math.round((toneFAt(y) - n.tone) * 100).toDouble() / 10.0
        dragHandle = PitchHandle(n, h.index, axis.msPosToNonExactTickPos(axis.tickPosToMsPos(n.position) + ms).toFloat(), n.tone + (pts[h.index].y / 10).toFloat(), false)
        invalidate()
    }

    private var drawPitchBase: FloatArray? = null

    /** Pitch (cents) without the deviation curve, computed when the stroke starts. */
    private fun basePitchCents(tick: Int): Double {
        val pc = drawPitchBase ?: return ((ctl.notes.lastOrNull { it.position <= tick }?.tone ?: 60) * 100).toDouble()
        val i = ((tick + 480) / 5).coerceIn(0, pc.size - 1)
        return pc[i] - (drawBase?.sample(tick.toDouble()) ?: 0.0)
    }

    private fun startPitchDraw(x: Float, y: Float): Mode {
        ctl.beginEdit(); editStarted = true
        drawBase = com.vokanta.core.project.Curve("pitd", 0.0, -1200.0, 1200.0).also { it.copyFrom(ctl.track.pitd) }
        drawPitchBase = try { com.vokanta.core.render.RenderEngine.computePitch(ctl.track, TimeAxis(ctl.project.bpm), -480, ctl.project.endTick + 3840) } catch (e: Exception) { null }
        drawPath.clear(); drawPath.add(x); drawPath.add(y)
        lastDrawTick = tickAt(x).toInt()
        lastDrawDev = toneFAt(y) * 100.0 - basePitchCents(lastDrawTick)
        ctl.track.pitd.set(lastDrawTick, lastDrawDev, lastDrawTick, lastDrawDev)
        return Mode.PDRAW
    }

    private fun drawPitch(x: Float, y: Float) {
        val tk = tickAt(x).toInt()
        val dev = toneFAt(y) * 100.0 - basePitchCents(tk)
        ctl.track.pitd.set(lastDrawTick, lastDrawDev, tk, dev)
        lastDrawTick = tk; lastDrawDev = dev
        drawPath.add(x); drawPath.add(y)
        invalidate()
    }

    private fun endPitch(x: Float, y: Float) {
        drawPath.clear(); drawBase = null; drawPitchBase = null; dragHandle = null
        finishEdit()
    }

    private fun previewKey(tone: Int) {
        if (tone < 0) return
        val n = Note(-1, 0, 480, tone, com.vokanta.app.AppState.get(context).defaultLyric)
        onPreview?.invoke(n)
    }

    private fun phonemeAt(x: Float): RPhoneme? {
        val plan = ctl.plan ?: return null
        val tick = tickAt(x)
        return plan.phonemes.lastOrNull { it.position <= tick + 6 * d * vp.tickPerPx && tick < it.end }
            ?: plan.phonemes.minByOrNull { Math.abs(it.position - tick) }
    }
}
