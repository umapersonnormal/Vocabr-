package com.vokanta.app.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

/** Vector icons drawn with Path on a 24x24 grid (original artwork). */
class IconDrawable(private val kind: Icon, private val color: Int, private val sizePx: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@IconDrawable.color; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("") override fun getOpacity() = PixelFormat.TRANSLUCENT

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24 * s) / 2, b.top + (b.height() - 24 * s) / 2)
        canvas.scale(s, s)
        paint.strokeWidth = 2f
        val p = Path()
        fun stroke() { paint.style = Paint.Style.STROKE; canvas.drawPath(p, paint); p.reset() }
        fun fill() { paint.style = Paint.Style.FILL; canvas.drawPath(p, paint); p.reset() }
        when (kind) {
            Icon.PLAY -> { p.moveTo(7f, 5f); p.lineTo(19f, 12f); p.lineTo(7f, 19f); p.close(); fill() }
            Icon.PAUSE -> { p.addRoundRect(RectF(6f, 5f, 10f, 19f), 1f, 1f, Path.Direction.CW); p.addRoundRect(RectF(14f, 5f, 18f, 19f), 1f, 1f, Path.Direction.CW); fill() }
            Icon.STOP -> { p.addRoundRect(RectF(6f, 6f, 18f, 18f), 2f, 2f, Path.Direction.CW); fill() }
            Icon.UNDO -> { p.moveTo(9f, 14f); p.lineTo(4f, 9f); p.lineTo(9f, 4f); p.moveTo(4f, 9f); p.lineTo(14f, 9f); p.cubicTo(18f, 9f, 20f, 12f, 20f, 15f); p.cubicTo(20f, 18f, 18f, 20f, 14f, 20f); p.lineTo(11f, 20f); stroke() }
            Icon.REDO -> { p.moveTo(15f, 14f); p.lineTo(20f, 9f); p.lineTo(15f, 4f); p.moveTo(20f, 9f); p.lineTo(10f, 9f); p.cubicTo(6f, 9f, 4f, 12f, 4f, 15f); p.cubicTo(4f, 18f, 6f, 20f, 10f, 20f); p.lineTo(13f, 20f); stroke() }
            Icon.SAVE -> { p.moveTo(5f, 4f); p.lineTo(16f, 4f); p.lineTo(20f, 8f); p.lineTo(20f, 20f); p.lineTo(4f, 20f); p.lineTo(4f, 5f); p.close(); p.moveTo(8f, 4f); p.lineTo(8f, 9f); p.lineTo(15f, 9f); p.lineTo(15f, 4f); p.moveTo(8f, 20f); p.lineTo(8f, 14f); p.lineTo(16f, 14f); p.lineTo(16f, 20f); stroke() }
            Icon.FOLDER -> { p.moveTo(3f, 6f); p.lineTo(9f, 6f); p.lineTo(11f, 8f); p.lineTo(21f, 8f); p.lineTo(21f, 19f); p.lineTo(3f, 19f); p.close(); stroke() }
            Icon.PLUS -> { p.moveTo(12f, 5f); p.lineTo(12f, 19f); p.moveTo(5f, 12f); p.lineTo(19f, 12f); stroke() }
            Icon.MORE -> { paint.style = Paint.Style.FILL; canvas.drawCircle(12f, 5f, 1.8f, paint); canvas.drawCircle(12f, 12f, 1.8f, paint); canvas.drawCircle(12f, 19f, 1.8f, paint) }
            Icon.SETTINGS -> { paint.style = Paint.Style.STROKE; canvas.drawCircle(12f, 12f, 3f, paint)
                for (i in 0 until 8) { val a = Math.toRadians(i * 45.0); p.moveTo(12f + 6f * Math.cos(a).toFloat(), 12f + 6f * Math.sin(a).toFloat()); p.lineTo(12f + 9f * Math.cos(a).toFloat(), 12f + 9f * Math.sin(a).toFloat()) }
                stroke(); canvas.drawCircle(12f, 12f, 6f, paint) }
            Icon.PEN -> { p.moveTo(4f, 20f); p.lineTo(5f, 15f); p.lineTo(16f, 4f); p.lineTo(20f, 8f); p.lineTo(9f, 19f); p.close(); p.moveTo(13f, 7f); p.lineTo(17f, 11f); stroke() }
            Icon.SELECT -> { paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(3f, 2.5f), 0f); p.addRect(4f, 4f, 20f, 20f, Path.Direction.CW); stroke(); paint.pathEffect = null }
            Icon.HAND -> { p.moveTo(8f, 13f); p.lineTo(8f, 5f); p.moveTo(11f, 12f); p.lineTo(11f, 4f); p.moveTo(14f, 12f); p.lineTo(14f, 5f); p.moveTo(17f, 12f); p.lineTo(17f, 7f); p.moveTo(8f, 13f); p.lineTo(6f, 11f); p.moveTo(17f, 12f); p.lineTo(17f, 15f); p.cubicTo(17f, 19f, 15f, 21f, 12f, 21f); p.cubicTo(9f, 21f, 7f, 19f, 5f, 15f); p.lineTo(5f, 13f); stroke() }
            Icon.TRASH -> { p.moveTo(4f, 7f); p.lineTo(20f, 7f); p.moveTo(9f, 7f); p.lineTo(9f, 4f); p.lineTo(15f, 4f); p.lineTo(15f, 7f); p.moveTo(6f, 7f); p.lineTo(7f, 20f); p.lineTo(17f, 20f); p.lineTo(18f, 7f); p.moveTo(10f, 11f); p.lineTo(10f, 16f); p.moveTo(14f, 11f); p.lineTo(14f, 16f); stroke() }
            Icon.COPY -> { p.addRoundRect(RectF(8f, 8f, 20f, 20f), 2f, 2f, Path.Direction.CW); p.moveTo(16f, 8f); p.lineTo(16f, 4f); p.lineTo(4f, 4f); p.lineTo(4f, 16f); p.lineTo(8f, 16f); stroke() }
            Icon.PASTE -> { p.addRoundRect(RectF(5f, 5f, 19f, 21f), 2f, 2f, Path.Direction.CW); p.moveTo(9f, 5f); p.lineTo(9f, 3f); p.lineTo(15f, 3f); p.lineTo(15f, 5f); p.moveTo(9f, 11f); p.lineTo(15f, 11f); p.moveTo(9f, 15f); p.lineTo(13f, 15f); stroke() }
            Icon.BACK -> { p.moveTo(15f, 5f); p.lineTo(8f, 12f); p.lineTo(15f, 19f); stroke() }
            Icon.VOICE -> { paint.style = Paint.Style.STROKE; canvas.drawCircle(12f, 8f, 4f, paint); p.moveTo(4f, 21f); p.cubicTo(4f, 15f, 20f, 15f, 20f, 21f); stroke() }
            Icon.MUSIC -> { p.moveTo(9f, 18f); p.lineTo(9f, 5f); p.lineTo(20f, 3f); p.lineTo(20f, 16f); stroke(); paint.style = Paint.Style.FILL; canvas.drawCircle(6.5f, 18f, 2.6f, paint); canvas.drawCircle(17.5f, 16f, 2.6f, paint) }
            Icon.DOWNLOAD -> { p.moveTo(12f, 4f); p.lineTo(12f, 15f); p.moveTo(7f, 10f); p.lineTo(12f, 15f); p.lineTo(17f, 10f); p.moveTo(5f, 20f); p.lineTo(19f, 20f); stroke() }
            Icon.UPLOAD -> { p.moveTo(12f, 15f); p.lineTo(12f, 4f); p.moveTo(7f, 9f); p.lineTo(12f, 4f); p.lineTo(17f, 9f); p.moveTo(5f, 20f); p.lineTo(19f, 20f); stroke() }
            Icon.SLIDERS -> { p.moveTo(4f, 7f); p.lineTo(20f, 7f); p.moveTo(4f, 17f); p.lineTo(20f, 17f); stroke(); paint.style = Paint.Style.FILL; canvas.drawCircle(9f, 7f, 2.6f, paint); canvas.drawCircle(15f, 17f, 2.6f, paint) }
            Icon.CURVE -> { p.moveTo(3f, 17f); p.cubicTo(8f, 17f, 8f, 7f, 12f, 7f); p.cubicTo(16f, 7f, 16f, 14f, 21f, 14f); stroke() }
            Icon.GRID -> { p.moveTo(4f, 4f); p.lineTo(4f, 20f); p.moveTo(10f, 4f); p.lineTo(10f, 20f); p.moveTo(16f, 4f); p.lineTo(16f, 20f); p.moveTo(4f, 12f); p.lineTo(20f, 12f); stroke() }
            Icon.FIT -> { p.moveTo(4f, 9f); p.lineTo(4f, 4f); p.lineTo(9f, 4f); p.moveTo(15f, 4f); p.lineTo(20f, 4f); p.lineTo(20f, 9f); p.moveTo(20f, 15f); p.lineTo(20f, 20f); p.lineTo(15f, 20f); p.moveTo(9f, 20f); p.lineTo(4f, 20f); p.lineTo(4f, 15f); stroke() }
            Icon.CLOSE -> { p.moveTo(6f, 6f); p.lineTo(18f, 18f); p.moveTo(18f, 6f); p.lineTo(6f, 18f); stroke() }
            Icon.CHEVRON_DOWN -> { p.moveTo(6f, 9f); p.lineTo(12f, 15f); p.lineTo(18f, 9f); stroke() }
            Icon.CHEVRON_UP -> { p.moveTo(6f, 15f); p.lineTo(12f, 9f); p.lineTo(18f, 15f); stroke() }
            Icon.LIBRARY -> { p.moveTo(5f, 4f); p.lineTo(5f, 20f); p.moveTo(10f, 4f); p.lineTo(10f, 20f); p.moveTo(14f, 5f); p.lineTo(19f, 19f); stroke() }
            Icon.WAVE -> { p.moveTo(3f, 12f); for (i in 0..8) { val x = 4f + i * 2f; p.lineTo(x, if (i % 2 == 0) 6f + (i % 3) * 2 else 18f - (i % 3) * 2) }; p.lineTo(21f, 12f); stroke() }
            Icon.PHONEME -> { p.moveTo(4f, 18f); p.lineTo(8f, 6f); p.lineTo(12f, 18f); p.moveTo(5.5f, 14f); p.lineTo(10.5f, 14f); p.moveTo(14f, 18f); p.lineTo(14f, 8f); p.cubicTo(14f, 5f, 20f, 5f, 20f, 9f); p.cubicTo(20f, 12f, 14f, 12f, 14f, 12f); stroke() }
            Icon.POINTS -> { p.moveTo(3f, 17f); p.cubicTo(8f, 17f, 8f, 7f, 12f, 7f); p.cubicTo(16f, 7f, 16f, 14f, 21f, 14f); stroke()
                paint.style = Paint.Style.FILL; canvas.drawCircle(3.5f, 17f, 2.4f, paint); canvas.drawCircle(12f, 7f, 2.4f, paint); canvas.drawCircle(20.5f, 14f, 2.4f, paint) }
            Icon.DRAW -> { p.moveTo(3f, 19f); p.cubicTo(6f, 12f, 9f, 18f, 12f, 12f); p.cubicTo(14f, 8f, 16f, 11f, 18f, 8f); stroke(); p.moveTo(17f, 4f); p.lineTo(21f, 8f); p.lineTo(16f, 13f); p.lineTo(12f, 13f); p.lineTo(12f, 9f); p.close(); stroke() }
            Icon.CHECK -> { p.moveTo(5f, 12f); p.lineTo(10f, 17f); p.lineTo(19f, 7f); stroke() }
        }
        canvas.restore()
    }
}

enum class Icon { PLAY, PAUSE, STOP, UNDO, REDO, SAVE, FOLDER, PLUS, MORE, SETTINGS, PEN, SELECT, HAND, TRASH, COPY, PASTE, BACK, VOICE, MUSIC,
    DOWNLOAD, UPLOAD, SLIDERS, CURVE, GRID, FIT, CLOSE, CHEVRON_DOWN, CHEVRON_UP, LIBRARY, WAVE, PHONEME, CHECK, POINTS, DRAW }
