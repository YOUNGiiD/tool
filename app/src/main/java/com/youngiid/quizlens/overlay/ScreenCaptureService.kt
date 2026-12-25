package com.youngiid.quizlens.overlay

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.core.app.NotificationCompat
import com.youngiid.quizlens.MainActivity
import com.youngiid.quizlens.QuizLensApp
import com.youngiid.quizlens.R
import com.youngiid.quizlens.domain.search.QuestionMatcher
import com.youngiid.quizlens.ocr.MlKitOcrEngine
import com.youngiid.quizlens.ocr.OcrLayoutParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Foreground MediaProjection service keeping a single persistent VirtualDisplay + ImageReader
 * session (compatible with Android 8–15 single-token MediaProjection restrictions) so users
 * only grant screen capture permission once per quiz session.
 */
class ScreenCaptureService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val scanning = AtomicBoolean(false)

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var overlayController: OverlayController? = null
    private val ocrEngine = MlKitOcrEngine()

    private var screenWidth = 1080
    private var screenHeight = 2400
    private var screenDensityDpi = 420

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START -> {
                startForegroundWithProjectionType()
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }

                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }

                setupProjectionAndOverlay(resultCode, resultData)
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithProjectionType() {
        ensureNotificationChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupProjectionAndOverlay(resultCode: Int, resultData: Intent) {
        teardownCaptureResources()

        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            screenWidth = bounds.width().coerceAtLeast(1)
            screenHeight = bounds.height().coerceAtLeast(1)
            screenDensityDpi = resources.displayMetrics.densityDpi
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(metrics)
            screenWidth = metrics.widthPixels.coerceAtLeast(1)
            screenHeight = metrics.heightPixels.coerceAtLeast(1)
            screenDensityDpi = metrics.densityDpi
        }

        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, resultData)
        if (projection == null) {
            stopSelf()
            return
        }

        val thread = HandlerThread("QuizLensCapture").apply { start() }
        val handler = Handler(thread.looper)
        captureThread = thread
        captureHandler = handler

        // Android 14+ mandates registering Callback before createVirtualDisplay
        projection.registerCallback(projectionCallback, handler)

        val reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 2)
        val display = projection.createVirtualDisplay(
            "QuizLensScreen",
            screenWidth,
            screenHeight,
            screenDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )

        mediaProjection = projection
        imageReader = reader
        virtualDisplay = display

        val app = application as QuizLensApp
        serviceScope.launch {
            val settings = app.preferences.settingsFlow.first()
            app.repository.ensureActiveIndexLoaded()

            overlayController?.detach()
            val controller = OverlayController(
                context = this@ScreenCaptureService,
                initialRoi = settings.roi,
                initialRoiEnabled = settings.roiEnabled,
                onTriggerScan = { performScan() },
                onSaveRoi = { roi, enabled ->
                    serviceScope.launch {
                        app.preferences.saveRoi(roi)
                        app.preferences.setRoiEnabled(enabled)
                    }
                },
                onCycleBank = { cycleActiveBank() },
                onStopService = { stopSelf() }
            )
            overlayController = controller
            controller.attach()
            _isRunning.value = true
        }
    }

    private fun cycleActiveBank() {
        val app = application as QuizLensApp
        serviceScope.launch {
            val banks = app.repository.banksFlow.first()
            if (banks.size <= 1) {
                val activeName = banks.firstOrNull()?.name ?: "未导入题库"
                overlayController?.showStatus(activeName, "当前仅有一套题库", isError = false)
                return@launch
            }
            val currentIdx = banks.indexOfFirst { it.isActive }.coerceAtLeast(0)
            val nextBank = banks[(currentIdx + 1) % banks.size]
            app.repository.setActiveBank(nextBank.id)
            overlayController?.showStatus(
                nextBank.name,
                "已切换至「${nextBank.name}」(${nextBank.questionCount}题)",
                isError = false
            )
        }
    }

    private fun performScan() {
        if (!scanning.compareAndSet(false, true)) return
        val app = application as QuizLensApp
        val controller = overlayController ?: run {
            scanning.set(false)
            return
        }

        serviceScope.launch {
            try {
                controller.setBusy(true)

                val activeBank = app.repository.activeBankFlow.first()
                val index = app.repository.ensureActiveIndexLoaded()
                if (activeBank == null || index == null || index.size == 0) {
                    controller.showStatus("未选择题库", "请先打开 App 导入并激活题库", isError = true)
                    return@launch
                }

                val settings = app.preferences.settingsFlow.first()
                val activeRoi = controller.getActiveRoiScreenRect(screenWidth, screenHeight)

                // Hide our own overlay windows briefly so the frame is clean
                controller.hideForCapture()
                delay(90L)

                val capturedBitmap = withContext(Dispatchers.Default) {
                    acquireLatestFrameBitmap()
                }
                controller.restoreAfterCapture()

                if (capturedBitmap == null) {
                    controller.showStatus(activeBank.name, "截屏帧暂不可用，请重试", isError = true)
                    return@launch
                }

                val cropOffsetX: Int
                val cropOffsetY: Int
                val ocrBitmap: Bitmap = if (activeRoi != null &&
                    activeRoi.width >= 32 &&
                    activeRoi.height >= 32
                ) {
                    val left = activeRoi.left.coerceIn(0, capturedBitmap.width - 1)
                    val top = activeRoi.top.coerceIn(0, capturedBitmap.height - 1)
                    val w = activeRoi.width.coerceAtMost(capturedBitmap.width - left)
                    val h = activeRoi.height.coerceAtMost(capturedBitmap.height - top)
                    cropOffsetX = left
                    cropOffsetY = top
                    Bitmap.createBitmap(capturedBitmap, left, top, w, h).also {
                        capturedBitmap.recycle()
                    }
                } else {
                    cropOffsetX = 0
                    cropOffsetY = 0
                    capturedBitmap
                }

                val ocrResult = try {
                    ocrEngine.recognize(ocrBitmap)
                } finally {
                    ocrBitmap.recycle()
                }

                val parsed = withContext(Dispatchers.Default) {
                    OcrLayoutParser.parse(ocrResult.lines, cropOffsetX, cropOffsetY)
                }

                if (parsed.fullNormText.isEmpty()) {
                    controller.showStatus(activeBank.name, "未识别到清晰文字，请调整选区重试", isError = true)
                    return@launch
                }

                val matcher = QuestionMatcher(
                    highConfidenceThreshold = settings.highConfidenceThreshold,
                    mediumConfidenceThreshold = settings.mediumConfidenceThreshold
                )
                val searchResponse = withContext(Dispatchers.Default) {
                    matcher.search(index, parsed, topResultCount = 3)
                }

                controller.showSearchResult(
                    bankName = activeBank.name,
                    response = searchResponse,
                    ocrMs = ocrResult.elapsedMs,
                    highlightDurationMs = settings.highlightDurationMs
                )
            } catch (t: Throwable) {
                controller.showStatus("识题助手", "识别异常：${t.localizedMessage ?: "未知错误"}", isError = true)
            } finally {
                controller.setBusy(false)
                scanning.set(false)
            }
        }
    }

    private fun acquireLatestFrameBitmap(): Bitmap? {
        val reader = imageReader ?: return null
        val image = reader.acquireLatestImage() ?: return null
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            val paddedWidth = image.width + rowPadding / pixelStride

            val rawBitmap = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)
            if (paddedWidth == image.width) {
                rawBitmap
            } else {
                Bitmap.createBitmap(rawBitmap, 0, 0, image.width, image.height).also {
                    rawBitmap.recycle()
                }
            }
        } finally {
            image.close()
        }
    }

    private fun teardownCaptureResources() {
        runCatching { virtualDisplay?.release() }
        runCatching { imageReader?.close() }
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        runCatching { captureThread?.quitSafely() }
        virtualDisplay = null
        imageReader = null
        mediaProjection = null
        captureThread = null
        captureHandler = null
    }

    override fun onDestroy() {
        _isRunning.value = false
        overlayController?.detach()
        overlayController = null
        teardownCaptureResources()
        ocrEngine.close()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.capture_channel_name),
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = getString(R.string.capture_channel_desc)
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildNotification(): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ScreenCaptureService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.capture_notif_title))
            .setContentText(getString(R.string.capture_notif_text))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .addAction(0, "停止识题", stopIntent)
            .build()
    }

    companion object {
        const val ACTION_START = "com.youngiid.quizlens.action.START_CAPTURE"
        const val ACTION_STOP = "com.youngiid.quizlens.action.STOP_CAPTURE"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "quizlens_capture_channel"
        private const val NOTIFICATION_ID = 1001

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun createStartIntent(context: Context, resultCode: Int, data: Intent): Intent {
            return Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
        }

        fun createStopIntent(context: Context): Intent {
            return Intent(context, ScreenCaptureService::class.java).apply {
                action = ACTION_STOP
            }
        }
    }
}
