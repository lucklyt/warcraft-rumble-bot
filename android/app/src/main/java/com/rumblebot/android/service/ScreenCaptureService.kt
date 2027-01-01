package com.rumblebot.android.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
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
import com.rumblebot.android.MainActivity
import com.rumblebot.android.R
import com.rumblebot.android.core.ConfigStore
import com.rumblebot.android.core.EngineSnapshot
import com.rumblebot.android.core.Frame
import com.rumblebot.android.core.UiMode

/**
 * Foreground service hosting MediaProjection + ImageReader screen capture
 * and the floating overlay controller.
 */
class ScreenCaptureService : Service() {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null

    private var overlayController: OverlayController? = null
    private var botController: BotController? = null
    private var lastNotificationUpdateMs: Long = 0L
    private var lastNotificationRunning: Boolean? = null

    private val frameLock = Any()
    private var latestFrame: Frame? = null

    private var captureWidth: Int = 0
    private var captureHeight: Int = 0
    private var captureDensityDpi: Int = 0
    private var shizukuOnlyMode: Boolean = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopEverything()
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        onStateChanged?.invoke(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopEverything()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_RUN -> {
                val bot = botController
                if (bot != null) {
                    if (bot.isRunning) {
                        bot.stop()
                    } else {
                        bot.start()
                        launchGameIfAvailable()
                    }
                    updateNotification(BotController.latestSnapshot, force = true)
                }
                return START_NOT_STICKY
            }
            ACTION_START_SHIZUKU, ACTION_START_ACCESSIBILITY -> {
                shizukuOnlyMode = true
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }
                releaseProjection()
                setupControllers()
                if (intent.getBooleanExtra(EXTRA_AUTO_RUN, false)) {
                    val bot = botController
                    if (bot != null && !bot.isRunning) {
                        bot.start()
                        launchGameIfAvailable()
                        updateNotification(BotController.latestSnapshot, force = true)
                    }
                }
            }
            ACTION_START -> {
                shizukuOnlyMode = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                } else {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode != Activity.RESULT_OK || resultData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                setupProjection(resultCode, resultData)
                setupControllers()
            }
        }
        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        resizeIfNeeded()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopEverything()
        stopSelf(startId)
    }

    override fun onDestroy() {
        stopEverything()
        if (instance === this) {
            instance = null
            onStateChanged?.invoke(false)
        }
        super.onDestroy()
    }

    fun getLatestFrame(): Frame? {
        resizeIfNeeded()
        return synchronized(frameLock) { latestFrame }
    }

    private fun readDisplayMetrics(): Triple<Int, Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(metrics)
        return Triple(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
    }

    private fun createImageReader(width: Int, height: Int, handler: Handler): ImageReader {
        val reader = ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        )
        reader.setOnImageAvailableListener({ ir ->
            val image = try {
                ir.acquireLatestImage()
            } catch (_: IllegalStateException) {
                null
            } ?: return@setOnImageAvailableListener
            try {
                val plane = image.planes[0]
                val buffer = plane.buffer
                val pixelStride = plane.pixelStride
                val rowStride = plane.rowStride
                val w = image.width
                val h = image.height
                val out = ByteArray(w * h * 4)

                if (pixelStride == 4 && rowStride == w * 4) {
                    buffer.rewind()
                    buffer.get(out, 0, out.size)
                } else {
                    val rowBytes = ByteArray(rowStride)
                    buffer.rewind()
                    for (y in 0 until h) {
                        val remaining = buffer.remaining()
                        val toRead = minOf(rowStride, remaining)
                        buffer.get(rowBytes, 0, toRead)
                        val dstOffset = y * w * 4
                        for (x in 0 until w) {
                            val srcOffset = x * pixelStride
                            out[dstOffset + x * 4] = rowBytes[srcOffset]
                            out[dstOffset + x * 4 + 1] = rowBytes[srcOffset + 1]
                            out[dstOffset + x * 4 + 2] = rowBytes[srcOffset + 2]
                            out[dstOffset + x * 4 + 3] = rowBytes[srcOffset + 3]
                        }
                    }
                }
                synchronized(frameLock) {
                    latestFrame = Frame(w, h, out)
                }
            } catch (_: IllegalStateException) {
                // ImageReader closed concurrently while draining the frame.
            } catch (_: Exception) {
                // Skip malformed or interrupted frame without crashing the capture thread.
            } finally {
                try {
                    image.close()
                } catch (_: Exception) {
                }
            }
        }, handler)
        return reader
    }

    @Synchronized
    private fun resizeIfNeeded() {
        val vd = virtualDisplay ?: return
        val handler = captureHandler ?: return
        val (w, h, dpi) = readDisplayMetrics()
        if (w <= 0 || h <= 0 || (w == captureWidth && h == captureHeight)) return

        val oldReader = imageReader
        oldReader?.setOnImageAvailableListener(null, null)

        captureWidth = w
        captureHeight = h
        captureDensityDpi = dpi

        val newReader = createImageReader(w, h, handler)
        imageReader = newReader
        vd.resize(w, h, dpi)
        vd.setSurface(newReader.surface)
        oldReader?.close()
        synchronized(frameLock) {
            latestFrame = null
        }
    }

    private fun setupProjection(resultCode: Int, data: Intent) {
        releaseProjection()

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = manager.getMediaProjection(resultCode, data) ?: return
        mediaProjection = projection
        projection.registerCallback(projectionCallback, null)

        val (w, h, dpi) = readDisplayMetrics()
        captureWidth = w
        captureHeight = h
        captureDensityDpi = dpi

        val thread = HandlerThread("RumbleCapture").apply { start() }
        captureThread = thread
        val handler = Handler(thread.looper)
        captureHandler = handler

        val reader = createImageReader(captureWidth, captureHeight, handler)
        imageReader = reader

        virtualDisplay = projection.createVirtualDisplay(
            "RumbleCaptureDisplay",
            captureWidth,
            captureHeight,
            captureDensityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            handler
        )
    }

    private fun setupControllers() {
        val useOverlay = ConfigStore(this).load().uiControlMode == UiMode.OVERLAY &&
            android.provider.Settings.canDrawOverlays(this)

        var bot = botController
        if (bot == null) {
            bot = BotController(this) { snapshot ->
                overlayController?.updateSnapshot(snapshot)
                updateNotification(snapshot, force = false)
            }
            botController = bot
        }

        if (useOverlay) {
            if (overlayController == null) {
                val overlay = OverlayController(
                    context = this,
                    onToggleRun = {
                        if (bot.isRunning) bot.stop() else bot.start()
                    },
                    onClose = {
                        bot.stop()
                        stopEverything()
                        stopSelf()
                    }
                )
                overlayController = overlay
                overlay.show()
            }
        } else {
            overlayController?.dismiss()
            overlayController = null
        }
        updateNotification(BotController.latestSnapshot, force = true)
    }

    private fun launchGameIfAvailable() {
        try {
            val launch = packageManager.getLaunchIntentForPackage("com.blizzard.arc") ?: return
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        } catch (_: Exception) {
        }
    }

    private fun stopEverything() {
        botController?.release()
        botController = null
        overlayController?.dismiss()
        overlayController = null
        releaseProjection()
    }

    private fun releaseProjection() {
        val reader = imageReader
        reader?.setOnImageAvailableListener(null, null)
        virtualDisplay?.release()
        virtualDisplay = null
        mediaProjection?.unregisterCallback(projectionCallback)
        mediaProjection?.stop()
        mediaProjection = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        reader?.close()
        imageReader = null
        synchronized(frameLock) {
            latestFrame = null
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun updateNotification(snapshot: EngineSnapshot, force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && lastNotificationRunning == snapshot.running && now - lastNotificationUpdateMs < 1500L) {
            return
        }
        lastNotificationRunning = snapshot.running
        lastNotificationUpdateMs = now
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(snapshot))
    }

    private fun buildNotification(snapshot: EngineSnapshot? = null): Notification {
        val openIntent = Intent(this, MainActivity::class.java)
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_TOGGLE_RUN
        }
        val pendingToggle = PendingIntent.getService(
            this,
            2,
            toggleIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ACTION_STOP
        }
        val pendingStop = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val lang = ConfigStore(this).load().appLanguage
        val isEn = lang.isEnglish
        val running = snapshot?.running ?: (botController?.isRunning == true)
        val baseTitle = if (isEn) "Rumble Bot" else getString(R.string.notification_title)
        val title = if (running) {
            "$baseTitle · ${if (isEn) "Running" else "运行中"}"
        } else {
            "$baseTitle · ${if (isEn) "Idle" else "待机"}"
        }
        val text = if (snapshot != null) {
            val s = snapshot.statistics
            val stText = if (!snapshot.running && snapshot.status == "待机") {
                if (isEn) "Idle" else "待机"
            } else snapshot.status
            if (isEn) {
                "$stText · ${s.total}G W${s.winsCompact} L${s.lossesCompact} · Arc ${s.arcEnergy} · ${s.elapsedText}"
            } else {
                "$stText · ${s.total}场 胜${s.winsCompact} 负${s.lossesCompact} · 弧光${s.arcEnergy} · ${s.elapsedText}"
            }
        } else {
            if (isEn) "Pull down notification to Start/Stop (no overlay needed)"
            else "下拉通知栏点击「开始」即可运行（无需悬浮窗权限）"
        }
        val toggleIcon = if (running) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val toggleLabel = if (running) (if (isEn) "Stop" else "停止") else (if (isEn) "Start" else "开始")
        val exitLabel = if (isEn) "Exit" else "退出"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(toggleIcon)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pendingOpen)
            .addAction(toggleIcon, toggleLabel, pendingToggle)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, exitLabel, pendingStop)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    fun refreshLanguage() {
        val lang = ConfigStore(this).load().appLanguage
        overlayController?.updateLanguage(lang)
        updateNotification(BotController.latestSnapshot, force = true)
    }

    companion object {
        const val ACTION_START = "com.rumblebot.android.action.START"
        const val ACTION_START_SHIZUKU = "com.rumblebot.android.action.START_SHIZUKU"
        const val ACTION_START_ACCESSIBILITY = "com.rumblebot.android.action.START_ACCESSIBILITY"
        const val ACTION_TOGGLE_RUN = "com.rumblebot.android.action.TOGGLE_RUN"
        const val ACTION_STOP = "com.rumblebot.android.action.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        const val EXTRA_AUTO_RUN = "auto_run"
        private const val CHANNEL_ID = "rumble_capture_channel"
        private const val NOTIFICATION_ID = 1001

        @Volatile
        var instance: ScreenCaptureService? = null
            private set

        @Volatile
        var onStateChanged: ((Boolean) -> Unit)? = null

        val isRunning: Boolean get() = instance != null
    }
}
