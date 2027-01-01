package com.rumblebot.android.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import com.rumblebot.android.core.AppLanguage
import com.rumblebot.android.core.Frame
import com.rumblebot.android.core.PointD
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor

enum class ShizukuStatus(val label: String) {
    NOT_INSTALLED("Shizuku：未安装"),
    NOT_RUNNING("Shizuku：未启动"),
    NO_PERMISSION("Shizuku：待授权"),
    CONNECTING("Shizuku：连接中"),
    READY("Shizuku：已就绪");

    fun label(lang: AppLanguage): String = if (!lang.isEnglish) label else when (this) {
        NOT_INSTALLED -> "Shizuku: Not Installed"
        NOT_RUNNING -> "Shizuku: Not Running"
        NO_PERMISSION -> "Shizuku: Need Permission"
        CONNECTING -> "Shizuku: Connecting"
        READY -> "Shizuku: Ready"
    }
}

/**
 * Manages Shizuku availability, permission requests, UserService binding,
 * and serialized shell input execution (`input tap/swipe/motionevent/keyevent`).
 */
object ShizukuController {
    private const val TAG = "RumbleBot-Shizuku"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    const val REQUEST_CODE = 10086

    private val mutex = Mutex()
    private val captureMutex = Mutex()

    @Volatile
    private var shellService: IShellService? = null

    @Volatile
    private var binding = false

    @Volatile
    private var listenersRegistered = false

    @Volatile
    var onStatusChanged: ((ShizukuStatus) -> Unit)? = null

    private var appContext: Context? = null

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        Log.i(TAG, "Shizuku binder received")
        if (hasPermission()) {
            bindServiceIfPossible()
        }
        notifyStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        Log.w(TAG, "Shizuku binder dead")
        shellService = null
        binding = false
        notifyStatus()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQUEST_CODE) {
                Log.i(TAG, "Shizuku permission result=$grantResult")
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    bindServiceIfPossible()
                }
                notifyStatus()
            }
        }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            Log.i(TAG, "ShellUserService connected")
            shellService = service?.let { IShellService.Stub.asInterface(it) }
            binding = false
            notifyStatus()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            Log.w(TAG, "ShellUserService disconnected")
            shellService = null
            binding = false
            notifyStatus()
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenersRegistered) {
            listenersRegistered = true
            try {
                Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
                Shizuku.addBinderDeadListener(binderDeadListener)
                Shizuku.addRequestPermissionResultListener(permissionResultListener)
            } catch (e: Throwable) {
                Log.w(TAG, "Failed to register Shizuku listeners", e)
            }
        }
        if (hasPermission()) {
            bindServiceIfPossible()
        }
    }

    fun isInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (_: Exception) {
        false
    }

    fun isRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun hasPermission(): Boolean = try {
        isRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun status(context: Context? = appContext): ShizukuStatus {
        val ctx = context
        if (ctx != null && !isInstalled(ctx)) return ShizukuStatus.NOT_INSTALLED
        if (!isRunning()) return ShizukuStatus.NOT_RUNNING
        if (!hasPermission()) return ShizukuStatus.NO_PERMISSION
        if (shellService != null) return ShizukuStatus.READY
        return if (binding) ShizukuStatus.CONNECTING else ShizukuStatus.CONNECTING
    }

    val isReady: Boolean
        get() = shellService != null && isRunning() && hasPermission()

    fun requestPermission() {
        try {
            if (!isRunning()) {
                openShizukuApp()
                return
            }
            if (!hasPermission()) {
                Shizuku.requestPermission(REQUEST_CODE)
            } else {
                bindServiceIfPossible()
            }
        } catch (e: Throwable) {
            Log.w(TAG, "requestPermission failed", e)
        }
    }

    fun openShizukuApp() {
        val ctx = appContext ?: return
        try {
            val intent = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) ?: return
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
        } catch (_: Exception) {
        }
    }

    fun bindServiceIfPossible() {
        val ctx = appContext ?: return
        if (!hasPermission() || shellService != null || binding) return
        binding = true
        try {
            val args = Shizuku.UserServiceArgs(
                ComponentName(ctx.packageName, ShellUserService::class.java.name)
            )
                .daemon(false)
                .processNameSuffix("shizuku_shell")
                .debuggable(false)
                .version(4)
            Shizuku.bindUserService(args, serviceConnection)
            notifyStatus()
        } catch (e: Throwable) {
            binding = false
            Log.w(TAG, "bindUserService failed", e)
            notifyStatus()
        }
    }

    suspend fun ensureReady(timeoutMs: Long = 3500L): Boolean {
        if (isReady) return true
        var waited = 0L
        while (waited < timeoutMs) {
            if (isReady) return true
            if (hasPermission()) {
                bindServiceIfPossible()
            }
            delay(100L)
            waited += 100L
        }
        return isReady
    }

    private fun notifyStatus() {
        onStatusChanged?.invoke(status())
    }

    private fun px(v: Double): Int = floor(v).toInt().coerceAtLeast(0)

    suspend fun tap(point: PointD): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val svc = shellService ?: return@withLock false
            try {
                svc.tap(px(point.x), px(point.y))
            } catch (e: Throwable) {
                Log.w(TAG, "tap failed", e)
                false
            }
        }
    }

    suspend fun swipe(from: PointD, to: PointD, durationMs: Long = 260L): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val svc = shellService ?: return@withLock false
                try {
                    svc.swipe(px(from.x), px(from.y), px(to.x), px(to.y), durationMs.toInt())
                } catch (e: Throwable) {
                    Log.w(TAG, "swipe failed", e)
                    false
                }
            }
        }

    suspend fun motionEvent(action: String, point: PointD): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val svc = shellService ?: return@withLock false
                try {
                    svc.motionEvent(action, px(point.x), px(point.y))
                } catch (e: Throwable) {
                    Log.w(TAG, "motionEvent $action failed", e)
                    false
                }
            }
        }

    suspend fun smoothMove(from: PointD, to: PointD, durationMs: Long = 180L): Boolean =
        withContext(Dispatchers.IO) {
            mutex.withLock {
                val svc = shellService ?: return@withLock false
                try {
                    svc.smoothMove(px(from.x), px(from.y), px(to.x), px(to.y), durationMs.toInt())
                } catch (e: Throwable) {
                    Log.w(TAG, "smoothMove failed", e)
                    false
                }
            }
        }

    suspend fun back(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val svc = shellService ?: return@withLock false
            try {
                svc.keyEvent(4)
            } catch (e: Throwable) {
                Log.w(TAG, "back failed", e)
                false
            }
        }
    }

    suspend fun home(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val svc = shellService ?: return@withLock false
            try {
                svc.keyEvent(3)
            } catch (e: Throwable) {
                Log.w(TAG, "home failed", e)
                false
            }
        }
    }

    suspend fun forceStop(packageName: String): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val svc = shellService ?: return@withLock false
            try {
                svc.forceStop(packageName)
            } catch (e: Throwable) {
                Log.w(TAG, "forceStop failed", e)
                false
            }
        }
    }

    /**
     * Captures the screen directly via Shizuku's privileged `screencap` over a pipe,
     * requiring no MediaProjection screen-recording consent popup.
     */
    suspend fun captureFrame(): Frame? = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            val svc = shellService ?: run {
                Log.w(TAG, "captureFrame skipped: shellService is null")
                return@withLock null
            }
            try {
                val pipe = ParcelFileDescriptor.createPipe()
                val readEnd = pipe[0]
                val writeEnd = pipe[1]

                var parsedFrame: Frame? = null
                coroutineScope {
                    val writer = async(Dispatchers.IO) {
                        try {
                            svc.captureToFd(writeEnd)
                        } catch (e: Throwable) {
                            Log.w(TAG, "captureToFd IPC failed", e)
                            false
                        } finally {
                            try {
                                writeEnd.close()
                            } catch (_: Exception) {
                            }
                        }
                    }

                    parsedFrame = FileInputStream(readEnd.fileDescriptor).use { input ->
                        // Read 12-byte header: width, height, format (uint32 LE)
                        val hdr = ByteArray(12)
                        var hRead = 0
                        while (hRead < 12) {
                            val n = input.read(hdr, hRead, 12 - hRead)
                            if (n <= 0) return@use null
                            hRead += n
                        }
                        val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
                        val width = bb.int
                        val height = bb.int
                        val format = bb.int
                        if (width <= 0 || height <= 0 || width > 10000 || height > 10000 || format != 1) {
                            Log.w(TAG, "Invalid screencap header: ${width}x${height} fmt=$format")
                            return@use null
                        }
                        val expectedBytes = width * height * 4
                        // Read remaining bytes (16-byte header on Android 12+ has 4 extra colorspace bytes)
                        val buf = ByteArray(expectedBytes + 4)
                        var total = 0
                        while (total < buf.size) {
                            val n = input.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        // Drain any unexpected trailing bytes so writer exits cleanly
                        val extra = ByteArray(4096)
                        var trailing = 0
                        while (true) {
                            val n = input.read(extra)
                            if (n <= 0) break
                            trailing += n
                        }
                        val allExtra = (total - expectedBytes) + trailing
                        val pixels = if (allExtra == 4) {
                            // Standard Android 12+ 16-byte header (4 colorspace bytes before pixels)
                            buf.copyOfRange(4, 4 + expectedBytes)
                        } else if (allExtra == 0 && total == expectedBytes) {
                            // Classic 12-byte header
                            buf.copyOfRange(0, expectedBytes)
                        } else {
                            Log.w(TAG, "Unexpected screencap size: width=$width height=$height total=$total trailing=$trailing")
                            return@use null
                        }
                        Frame(width, height, pixels)
                    }

                    try {
                        readEnd.close()
                    } catch (_: Exception) {
                    }
                    val ok = writer.await()
                    if (!ok) {
                        Log.w(TAG, "captureToFd returned false")
                        parsedFrame = null
                    }
                }
                parsedFrame
            } catch (e: Throwable) {
                Log.w(TAG, "captureFrame failed", e)
                null
            }
        }
    }
}
