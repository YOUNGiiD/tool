package com.youngiid.quizlens.overlay

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs

/**
 * Draggable edge-snapping floating trigger button.
 * - Single tap: trigger OCR + question search
 * - Double tap: toggle ROI selection box editing
 * - Long press: stop floating service / open quick controls
 */
@SuppressLint("ViewConstructor")
class FloatingBallView(
    context: Context,
    private val onSingleTap: () -> Unit,
    private val onDoubleTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onDragMove: (dx: Int, dy: Int) -> Unit,
    private val onDragEnd: () -> Unit
) : View(context) {

    private val density = context.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val sizePx = (54f * density).toInt()

    var isBusy: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var isRoiActive: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#E61565C0")
        setShadowLayer(6f * density, 0f, 3f * density, Color.parseColor("#55000000"))
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = Color.WHITE
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * density
        textAlign = Paint.Align.CENTER
        isFakeBoldText = true
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var dragging = false
    private var longPressTriggered = false
    private var lastTapUpTime = 0L

    private val pendingSingleTap = Runnable {
        onSingleTap()
    }

    private val longPressRunnable = Runnable {
        if (!dragging) {
            longPressTriggered = true
            removeCallbacks(pendingSingleTap)
            onLongPress()
        }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx, sizePx)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f) - 4f * density

        bgPaint.color = when {
            isBusy -> Color.parseColor("#E6EF6C00")
            isRoiActive -> Color.parseColor("#E600796B")
            else -> Color.parseColor("#E61565C0")
        }
        canvas.drawCircle(cx, cy, radius, bgPaint)
        canvas.drawCircle(cx, cy, radius - 2f * density, ringPaint)

        val label = when {
            isBusy -> "..."
            isRoiActive -> "框"
            else -> "识"
        }
        val fm = textPaint.fontMetrics
        val baseline = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(label, cx, baseline, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                dragging = false
                longPressTriggered = false
                postDelayed(longPressRunnable, 550L)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dxTotal = event.rawX - downRawX
                val dyTotal = event.rawY - downRawY
                if (!dragging && (abs(dxTotal) > touchSlop || abs(dyTotal) > touchSlop)) {
                    dragging = true
                    removeCallbacks(longPressRunnable)
                    removeCallbacks(pendingSingleTap)
                }
                if (dragging) {
                    val dx = (event.rawX - lastRawX).toInt()
                    val dy = (event.rawY - lastRawY).toInt()
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    if (dx != 0 || dy != 0) {
                        onDragMove(dx, dy)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPressRunnable)
                if (dragging) {
                    onDragEnd()
                } else if (!longPressTriggered && event.actionMasked == MotionEvent.ACTION_UP) {
                    val now = SystemClock.uptimeMillis()
                    if (now - lastTapUpTime <= 260L) {
                        removeCallbacks(pendingSingleTap)
                        lastTapUpTime = 0L
                        onDoubleTap()
                    } else {
                        lastTapUpTime = now
                        postDelayed(pendingSingleTap, 270L)
                    }
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
