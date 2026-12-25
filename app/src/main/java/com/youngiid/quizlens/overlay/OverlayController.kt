package com.youngiid.quizlens.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.youngiid.quizlens.data.preferences.NormalizedRoi
import com.youngiid.quizlens.domain.model.MappedAnswerOption
import com.youngiid.quizlens.domain.model.QuestionMatchCandidate
import com.youngiid.quizlens.domain.model.ScreenRect
import com.youngiid.quizlens.domain.model.SearchResponse

/**
 * Coordinates the 4 independent WindowManager overlay layers:
 * 1. FloatingBallView (always interactive trigger)
 * 2. RoiOverlayView (interactive when editing, pass-through dashed border when locked)
 * 3. HighlightOverlayView (always non-touchable full-screen answer BBox highlights)
 * 4. ResultCardView (draggable floating answer card)
 */
class OverlayController(
    private val context: Context,
    initialRoi: NormalizedRoi,
    initialRoiEnabled: Boolean,
    private val onTriggerScan: () -> Unit,
    private val onSaveRoi: (NormalizedRoi, Boolean) -> Unit,
    private val onCycleBank: () -> Unit,
    private val onStopService: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val displayMetrics: DisplayMetrics get() = context.resources.displayMetrics

    private var highlightClearRunnable: Runnable? = null

    private var ballView: FloatingBallView? = null
    private var ballParams: WindowManager.LayoutParams? = null

    private var roiView: RoiOverlayView? = null
    private var roiParams: WindowManager.LayoutParams? = null
    private var roiEnabled: Boolean = initialRoiEnabled
    private var currentRoi: NormalizedRoi = initialRoi

    private var highlightView: HighlightOverlayView? = null

    private var cardView: ResultCardView? = null
    private var cardParams: WindowManager.LayoutParams? = null
    private var cardVisible: Boolean = false

    fun attach() {
        mainHandler.post {
            attachHighlightLayer()
            if (roiEnabled) {
                attachRoiLayer(editMode = false)
            }
            attachResultCardLayer()
            attachFloatingBallLayer()
        }
    }

    fun detach() {
        mainHandler.post {
            cancelHighlightClear()
            removeViewSafe(ballView)
            removeViewSafe(roiView)
            removeViewSafe(highlightView)
            removeViewSafe(cardView)
            ballView = null
            roiView = null
            highlightView = null
            cardView = null
        }
    }

    fun setBusy(busy: Boolean) {
        mainHandler.post {
            ballView?.isBusy = busy
        }
    }

    /**
     * Temporarily hides transient overlays (result card, highlight boxes, ROI outline)
     * right before grabbing a screenshot so OCR never reads our own UI text.
     */
    fun hideForCapture() {
        mainHandler.post {
            cardView?.visibility = View.INVISIBLE
            highlightView?.visibility = View.INVISIBLE
            roiView?.visibility = View.INVISIBLE
            ballView?.visibility = View.INVISIBLE
        }
    }

    fun restoreAfterCapture() {
        mainHandler.post {
            ballView?.visibility = View.VISIBLE
            if (roiEnabled) roiView?.visibility = View.VISIBLE
            highlightView?.visibility = View.VISIBLE
            if (cardVisible) cardView?.visibility = View.VISIBLE
        }
    }

    fun getActiveRoiScreenRect(captureWidth: Int, captureHeight: Int): ScreenRect? {
        if (!roiEnabled) return null
        val view = roiView
        if (view != null) {
            return view.getScreenRoiRect(captureWidth, captureHeight)
        }
        val l = (currentRoi.left * captureWidth).toInt().coerceIn(0, captureWidth - 1)
        val t = (currentRoi.top * captureHeight).toInt().coerceIn(0, captureHeight - 1)
        val r = (currentRoi.right * captureWidth).toInt().coerceIn(l + 1, captureWidth)
        val b = (currentRoi.bottom * captureHeight).toInt().coerceIn(t + 1, captureHeight)
        return ScreenRect(l, t, r, b)
    }

    fun showStatus(bankName: String, message: String, isError: Boolean = false) {
        mainHandler.post {
            cardVisible = true
            cardView?.visibility = View.VISIBLE
            cardView?.showStatus(bankName, message, isError)
            highlightView?.clear()
        }
    }

    fun showSearchResult(
        bankName: String,
        response: SearchResponse,
        ocrMs: Double,
        highlightDurationMs: Long
    ) {
        mainHandler.post {
            cardVisible = true
            cardView?.visibility = View.VISIBLE
            cardView?.showSearchResult(bankName, response, ocrMs)

            val top = response.candidates.firstOrNull()
            if (top != null) {
                showHighlights(top.answerMapping.matchedOptions, highlightDurationMs)
            } else {
                highlightView?.clear()
            }
        }
    }

    fun toggleRoiEditor() {
        mainHandler.post {
            val view = roiView
            if (view == null) {
                roiEnabled = true
                ballView?.isRoiActive = true
                attachRoiLayer(editMode = true)
            } else if (!view.isEditMode) {
                setRoiEditMode(true)
            } else {
                // Already editing -> lock it
                val norm = view.currentNormalizedRoi()
                currentRoi = norm
                setRoiEditMode(false)
                onSaveRoi(norm, true)
            }
        }
    }

    private fun showHighlights(items: List<MappedAnswerOption>, durationMs: Long) {
        cancelHighlightClear()
        highlightView?.setHighlights(items)
        if (items.isNotEmpty() && durationMs > 0L) {
            val r = Runnable { highlightView?.clear() }
            highlightClearRunnable = r
            mainHandler.postDelayed(r, durationMs)
        }
    }

    private fun cancelHighlightClear() {
        highlightClearRunnable?.let { mainHandler.removeCallbacks(it) }
        highlightClearRunnable = null
    }

    private fun attachHighlightLayer() {
        val view = HighlightOverlayView(context)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        highlightView = view
        windowManager.addView(view, params)
    }

    private fun attachRoiLayer(editMode: Boolean) {
        val view = RoiOverlayView(
            context = context,
            initialRoi = currentRoi,
            onConfirmLock = { norm ->
                currentRoi = norm
                roiEnabled = true
                ballView?.isRoiActive = true
                setRoiEditMode(false)
                onSaveRoi(norm, true)
            },
            onDisableRoi = {
                roiEnabled = false
                ballView?.isRoiActive = false
                removeViewSafe(roiView)
                roiView = null
                roiParams = null
                onSaveRoi(currentRoi, false)
            }
        ).apply {
            isEditMode = editMode
        }

        val flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (editMode) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            flags,
            PixelFormat.TRANSLUCENT
        )
        roiView = view
        roiParams = params
        windowManager.addView(view, params)
    }

    private fun setRoiEditMode(editMode: Boolean) {
        val view = roiView ?: return
        val params = roiParams ?: return
        view.isEditMode = editMode
        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            if (editMode) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        windowManager.updateViewLayout(view, params)
    }

    private fun attachResultCardLayer() {
        val screenW = displayMetrics.widthPixels
        val cardWidth = (screenW * 0.90f).toInt().coerceAtMost((360 * displayMetrics.density).toInt())

        val params = WindowManager.LayoutParams(
            cardWidth,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screenW - cardWidth) / 2
            y = (72 * displayMetrics.density).toInt()
        }

        val view = ResultCardView(
            context = context,
            onDragMove = { dx, dy ->
                params.x = (params.x + dx).coerceIn(0, (displayMetrics.widthPixels - cardWidth).coerceAtLeast(0))
                params.y = (params.y + dy).coerceIn(0, (displayMetrics.heightPixels - 120).coerceAtLeast(0))
                cardView?.let { windowManager.updateViewLayout(it, params) }
            },
            onSelectCandidate = { candidate: QuestionMatchCandidate ->
                showHighlights(candidate.answerMapping.matchedOptions, 4500L)
            },
            onSwitchBank = { onCycleBank() },
            onToggleRoi = { toggleRoiEditor() },
            onClose = {
                cardVisible = false
                cardView?.visibility = View.GONE
                highlightView?.clear()
            }
        ).apply {
            visibility = View.GONE
        }

        cardView = view
        cardParams = params
        windowManager.addView(view, params)
    }

    private fun attachFloatingBallLayer() {
        val screenW = displayMetrics.widthPixels
        val screenH = displayMetrics.heightPixels
        val ballSizePx = (54 * displayMetrics.density).toInt()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenW - ballSizePx - (12 * displayMetrics.density).toInt()
            y = (screenH * 0.42f).toInt()
        }

        val view = FloatingBallView(
            context = context,
            onSingleTap = { onTriggerScan() },
            onDoubleTap = { toggleRoiEditor() },
            onLongPress = { onStopService() },
            onDragMove = { dx, dy ->
                params.x = (params.x + dx).coerceIn(0, (displayMetrics.widthPixels - ballSizePx).coerceAtLeast(0))
                params.y = (params.y + dy).coerceIn(0, (displayMetrics.heightPixels - ballSizePx).coerceAtLeast(0))
                ballView?.let { windowManager.updateViewLayout(it, params) }
            },
            onDragEnd = {
                // Snap ball cleanly to nearest horizontal edge
                val mid = displayMetrics.widthPixels / 2
                val margin = (8 * displayMetrics.density).toInt()
                params.x = if (params.x + ballSizePx / 2 < mid) {
                    margin
                } else {
                    (displayMetrics.widthPixels - ballSizePx - margin).coerceAtLeast(0)
                }
                ballView?.let { windowManager.updateViewLayout(it, params) }
            }
        ).apply {
            isRoiActive = roiEnabled
        }

        ballView = view
        ballParams = params
        windowManager.addView(view, params)
    }

    private fun removeViewSafe(view: View?) {
        if (view != null) {
            runCatching { windowManager.removeView(view) }
        }
    }
}
