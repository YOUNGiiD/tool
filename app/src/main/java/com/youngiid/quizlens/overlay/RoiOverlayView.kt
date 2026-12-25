package com.youngiid.quizlens.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import com.youngiid.quizlens.data.preferences.NormalizedRoi
import com.youngiid.quizlens.domain.model.ScreenRect
import kotlin.math.hypot

/**
 * Transparent adjustable Region-Of-Interest (ROI) overlay.
 * - In edit mode: users drag inside to move or drag any of the 4 corners to resize,
 *   and tap the action pills ("锁定选区" / "关闭选区") to lock or disable ROI.
 * - In locked mode: WindowManager applies FLAG_NOT_TOUCHABLE so touches pass through to
 *   the underlying quiz app while a subtle dashed outline remains visible.
 */
@SuppressLint("ViewConstructor")
class RoiOverlayView(
    context: Context,
    initialRoi: NormalizedRoi,
    private val onConfirmLock: (NormalizedRoi) -> Unit,
    private val onDisableRoi: () -> Unit
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val minSizePx = 120f * density
    private val handleRadius = 11f * density
    private val hitRadius = 32f * density

    var isEditMode: Boolean = true
        set(value) {
            field = value
            invalidate()
        }

    private var roiNorm: NormalizedRoi = initialRoi
    private val roiRect = RectF()
    private val lockBtnRect = RectF()
    private val closeBtnRect = RectF()

    private val dimPaint = Paint().apply {
        color = Color.parseColor("#44000000")
        style = Paint.Style.FILL
    }

    private val borderEditPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00BCD4")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }

    private val borderLockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AA00BCD4")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        pathEffect = DashPathEffect(floatArrayOf(14f * density, 8f * density), 0f)
    }

    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00BCD4")
        style = Paint.Style.FILL
    }

    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private val btnFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EE1565C0")
        style = Paint.Style.FILL
    }

    private val btnSecondaryFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#DD455A64")
        style = Paint.Style.FILL
    }

    private val btnTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12.5f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private val hintTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 12f * density
        textAlign = Paint.Align.LEFT
    }

    private enum class DragMode { NONE, MOVE, TL, TR, BL, BR }

    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            roiRect.set(
                roiNorm.left * w,
                roiNorm.top * h,
                roiNorm.right * w,
                roiNorm.bottom * h
            )
            clampRect(w.toFloat(), h.toFloat())
        }
    }

    fun getScreenRoiRect(screenWidth: Int, screenHeight: Int): ScreenRect {
        val norm = currentNormalizedRoi()
        val l = (norm.left * screenWidth).toInt().coerceIn(0, screenWidth - 1)
        val t = (norm.top * screenHeight).toInt().coerceIn(0, screenHeight - 1)
        val r = (norm.right * screenWidth).toInt().coerceIn(l + 1, screenWidth)
        val b = (norm.bottom * screenHeight).toInt().coerceIn(t + 1, screenHeight)
        return ScreenRect(l, t, r, b)
    }

    fun currentNormalizedRoi(): NormalizedRoi {
        if (width <= 0 || height <= 0) return roiNorm
        return NormalizedRoi(
            left = (roiRect.left / width).coerceIn(0f, 0.92f),
            top = (roiRect.top / height).coerceIn(0f, 0.92f),
            right = (roiRect.right / width).coerceIn(0.08f, 1f),
            bottom = (roiRect.bottom / height).coerceIn(0.08f, 1f)
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (roiRect.isEmpty) return

        if (isEditMode) {
            // Draw translucent dim outside ROI
            canvas.drawRect(0f, 0f, width.toFloat(), roiRect.top, dimPaint)
            canvas.drawRect(0f, roiRect.bottom, width.toFloat(), height.toFloat(), dimPaint)
            canvas.drawRect(0f, roiRect.top, roiRect.left, roiRect.bottom, dimPaint)
            canvas.drawRect(roiRect.right, roiRect.top, width.toFloat(), roiRect.bottom, dimPaint)

            canvas.drawRect(roiRect, borderEditPaint)

            // Draw 4 corner resize handles
            val corners = listOf(
                roiRect.left to roiRect.top,
                roiRect.right to roiRect.top,
                roiRect.left to roiRect.bottom,
                roiRect.right to roiRect.bottom
            )
            for ((cx, cy) in corners) {
                canvas.drawCircle(cx, cy, handleRadius, handlePaint)
                canvas.drawCircle(cx, cy, handleRadius, handleStrokePaint)
            }

            // Draw inline action pills below (or inside) ROI
            val pillW = 88f * density
            val pillH = 34f * density
            val gap = 10f * density
            val pillsTop = if (roiRect.bottom + pillH + 16f * density < height) {
                roiRect.bottom + 12f * density
            } else {
                roiRect.bottom - pillH - 12f * density
            }
            val centerX = roiRect.centerX().coerceIn(pillW + gap, width - pillW - gap)

            lockBtnRect.set(centerX - pillW - gap / 2f, pillsTop, centerX - gap / 2f, pillsTop + pillH)
            closeBtnRect.set(centerX + gap / 2f, pillsTop, centerX + pillW + gap / 2f, pillsTop + pillH)

            val r = 17f * density
            canvas.drawRoundRect(lockBtnRect, r, r, btnFillPaint)
            canvas.drawRoundRect(closeBtnRect, r, r, btnSecondaryFillPaint)

            val fm = btnTextPaint.fontMetrics
            val textOffset = -(fm.ascent + fm.descent) / 2f
            canvas.drawText("锁定选区", lockBtnRect.centerX(), lockBtnRect.centerY() + textOffset, btnTextPaint)
            canvas.drawText("全屏识别", closeBtnRect.centerX(), closeBtnRect.centerY() + textOffset, btnTextPaint)

            canvas.drawText(
                "拖动四角框定题目与选项区域",
                roiRect.left + 8f * density,
                (roiRect.top - 10f * density).coerceAtLeast(24f * density),
                hintTextPaint
            )
        } else {
            // Subtle locked outline (touch passes through)
            canvas.drawRect(roiRect, borderLockedPaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEditMode) return false
        val x = event.x
        val y = event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (lockBtnRect.contains(x, y)) {
                    roiNorm = currentNormalizedRoi()
                    onConfirmLock(roiNorm)
                    return true
                }
                if (closeBtnRect.contains(x, y)) {
                    onDisableRoi()
                    return true
                }

                dragMode = when {
                    near(x, y, roiRect.left, roiRect.top) -> DragMode.TL
                    near(x, y, roiRect.right, roiRect.top) -> DragMode.TR
                    near(x, y, roiRect.left, roiRect.bottom) -> DragMode.BL
                    near(x, y, roiRect.right, roiRect.bottom) -> DragMode.BR
                    roiRect.contains(x, y) -> DragMode.MOVE
                    else -> DragMode.NONE
                }
                lastX = x
                lastY = y
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y
                val w = width.toFloat()
                val h = height.toFloat()

                when (dragMode) {
                    DragMode.MOVE -> {
                        roiRect.offset(dx, dy)
                        if (roiRect.left < 0f) roiRect.offset(-roiRect.left, 0f)
                        if (roiRect.top < 0f) roiRect.offset(0f, -roiRect.top)
                        if (roiRect.right > w) roiRect.offset(w - roiRect.right, 0f)
                        if (roiRect.bottom > h) roiRect.offset(0f, h - roiRect.bottom)
                    }
                    DragMode.TL -> {
                        roiRect.left = (roiRect.left + dx).coerceIn(0f, roiRect.right - minSizePx)
                        roiRect.top = (roiRect.top + dy).coerceIn(0f, roiRect.bottom - minSizePx)
                    }
                    DragMode.TR -> {
                        roiRect.right = (roiRect.right + dx).coerceIn(roiRect.left + minSizePx, w)
                        roiRect.top = (roiRect.top + dy).coerceIn(0f, roiRect.bottom - minSizePx)
                    }
                    DragMode.BL -> {
                        roiRect.left = (roiRect.left + dx).coerceIn(0f, roiRect.right - minSizePx)
                        roiRect.bottom = (roiRect.bottom + dy).coerceIn(roiRect.top + minSizePx, h)
                    }
                    DragMode.BR -> {
                        roiRect.right = (roiRect.right + dx).coerceIn(roiRect.left + minSizePx, w)
                        roiRect.bottom = (roiRect.bottom + dy).coerceIn(roiRect.top + minSizePx, h)
                    }
                    DragMode.NONE -> Unit
                }
                if (dragMode != DragMode.NONE) {
                    roiNorm = currentNormalizedRoi()
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun clampRect(w: Float, h: Float) {
        roiRect.left = roiRect.left.coerceIn(0f, (w - minSizePx).coerceAtLeast(0f))
        roiRect.top = roiRect.top.coerceIn(0f, (h - minSizePx).coerceAtLeast(0f))
        roiRect.right = roiRect.right.coerceIn(roiRect.left + minSizePx, w)
        roiRect.bottom = roiRect.bottom.coerceIn(roiRect.top + minSizePx, h)
    }

    private fun near(x: Float, y: Float, tx: Float, ty: Float): Boolean {
        return hypot(x - tx, y - ty) <= hitRadius
    }
}
