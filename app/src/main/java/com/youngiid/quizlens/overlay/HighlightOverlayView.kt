package com.youngiid.quizlens.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import com.youngiid.quizlens.domain.model.MappedAnswerOption

/**
 * Non-touchable full-screen overlay that draws crisp green highlight boxes directly
 * over the matched correct options on the user's screen.
 */
class HighlightOverlayView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density
    private var highlights: List<MappedAnswerOption> = emptyList()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#332E7D32")
        style = Paint.Style.FILL
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EE2E7D32")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EE2E7D32")
        style = Paint.Style.FILL
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 11.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val tempRect = RectF()
    private val badgeRect = RectF()

    fun setHighlights(items: List<MappedAnswerOption>) {
        highlights = items
        invalidate()
    }

    fun clear() {
        highlights = emptyList()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (highlights.isEmpty()) return

        val pad = 6f * density
        val corner = 8f * density
        val badgeW = 36f * density
        val badgeH = 20f * density
        val fm = badgeTextPaint.fontMetrics
        val textOffset = -(fm.ascent + fm.descent) / 2f

        for (item in highlights) {
            val box = item.screenOption.bbox
            tempRect.set(
                (box.left - pad).coerceAtLeast(0f),
                (box.top - pad).coerceAtLeast(0f),
                (box.right + pad).coerceAtMost(width.toFloat()),
                (box.bottom + pad).coerceAtMost(height.toFloat())
            )
            canvas.drawRoundRect(tempRect, corner, corner, fillPaint)
            canvas.drawRoundRect(tempRect, corner, corner, strokePaint)

            val bx = (tempRect.right - badgeW).coerceAtLeast(tempRect.left)
            val by = (tempRect.top - badgeH + 2f * density).coerceAtLeast(0f)
            badgeRect.set(bx, by, bx + badgeW, by + badgeH)
            canvas.drawRoundRect(badgeRect, 6f * density, 6f * density, badgePaint)
            canvas.drawText(
                "✓ ${item.screenOption.label}",
                badgeRect.centerX(),
                badgeRect.centerY() + textOffset,
                badgeTextPaint
            )
        }
    }
}
