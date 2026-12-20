package com.openstation.launcher

import android.graphics.Canvas
import android.graphics.Paint
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import kotlin.math.ceil

private const val CIRCLED_EXCLAMATION = "!\u20DD"

// Some senders use a combining circle. The Portal's fallback font puts it over the previous letter.
internal fun String.withMusicSymbols(): CharSequence {
    var index = indexOf(CIRCLED_EXCLAMATION)
    if (index < 0) return this
    val styled = SpannableString(this)
    while (index >= 0) {
        val end = index + CIRCLED_EXCLAMATION.length
        styled.setSpan(CircledExclamationSpan(), index, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        index = indexOf(CIRCLED_EXCLAMATION, end)
    }
    return styled
}

private class CircledExclamationSpan : ReplacementSpan() {
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }

    override fun getSize(
        paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?
    ): Int {
        if (fm != null) paint.getFontMetricsInt(fm)
        return ceil(paint.textSize * 0.84f).toInt()
    }

    override fun draw(
        canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float,
        top: Int, y: Int, bottom: Int, paint: Paint
    ) {
        val em = paint.textSize
        val cx = x + 0.42f * em
        val cy = y - 0.34f * em
        ink.color = paint.color
        ink.style = Paint.Style.STROKE
        ink.strokeWidth = 0.06f * em
        canvas.drawCircle(cx, cy, 0.34f * em, ink)
        ink.strokeWidth = 0.08f * em
        canvas.drawLine(cx, cy - 0.16f * em, cx, cy + 0.02f * em, ink)
        ink.style = Paint.Style.FILL
        canvas.drawCircle(cx, cy + 0.16f * em, 0.046f * em, ink)
    }
}
