package com.rumblebot.android.shizuku

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged shell process (ADB uid 2000).
 * Uses direct `InputManager.injectInputEvent` for 60Hz continuous human-like
 * curved drags with zero subprocess spawn overhead, and falls back to `input`
 * CLI commands if reflection is unavailable on a given ROM.
 */
class ShellUserService : IShellService.Stub() {

    private var injectorTarget: Any? = null
    private var injectMethod: Method? = null
    private var injectorChecked = false
    private var activeDownTime: Long = 0L

    override fun destroy() {
        exitProcess(0)
    }

    override fun tap(x: Int, y: Int): Boolean {
        if (ensureInjector()) {
            val downTime = SystemClock.uptimeMillis()
            val okDown = injectMotion(MotionEvent.ACTION_DOWN, downTime, downTime, x.toFloat(), y.toFloat())
            SystemClock.sleep(Random.nextLong(42L, 76L))
            val okUp = injectMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), x.toFloat(), y.toFloat())
            if (okDown && okUp) return true
        }
        return exec("input", "tap", x.toString(), y.toString())
    }

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        if (ensureInjector()) {
            val downTime = SystemClock.uptimeMillis()
            if (injectMotion(MotionEvent.ACTION_DOWN, downTime, downTime, x1.toFloat(), y1.toFloat())) {
                activeDownTime = downTime
                SystemClock.sleep(Random.nextLong(25L, 45L))
                val moved = smoothMove(x1, y1, x2, y2, durationMs.coerceAtLeast(120))
                SystemClock.sleep(Random.nextLong(15L, 30L))
                val up = injectMotion(MotionEvent.ACTION_UP, downTime, SystemClock.uptimeMillis(), x2.toFloat(), y2.toFloat())
                activeDownTime = 0L
                if (moved && up) return true
            }
            activeDownTime = 0L
        }
        return exec("input", "swipe", x1.toString(), y1.toString(), x2.toString(), y2.toString(), durationMs.coerceAtLeast(1).toString())
    }

    override fun motionEvent(action: String, x: Int, y: Int): Boolean {
        if (action !in ALLOWED_MOTION_ACTIONS) return false
        if (ensureInjector()) {
            val now = SystemClock.uptimeMillis()
            val evAction = when (action) {
                "DOWN" -> {
                    activeDownTime = now
                    MotionEvent.ACTION_DOWN
                }
                "MOVE" -> MotionEvent.ACTION_MOVE
                "UP" -> MotionEvent.ACTION_UP
                "CANCEL" -> MotionEvent.ACTION_CANCEL
                else -> return false
            }
            val downTime = if (activeDownTime > 0L) activeDownTime else now
            val ok = injectMotion(evAction, downTime, now, x.toFloat(), y.toFloat())
            if (action == "UP" || action == "CANCEL") {
                activeDownTime = 0L
            }
            if (ok) return true
        }
        return exec("input", "motionevent", action, x.toString(), y.toString())
    }

    /**
     * Injects a continuous ~60Hz quadratic-Bézier curved drag with ease-in-out
     * velocity from (x1, y1) to (x2, y2).
     */
    override fun smoothMove(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean {
        val dur = durationMs.coerceIn(60, 1200)
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        val dist = hypot(dx, dy)
        val steps = if (ensureInjector()) {
            max(6, (dur / 16))
        } else {
            3
        }

        // Subtle perpendicular offset for natural human thumb/finger arc.
        val curveAmp = (dist * Random.nextDouble(0.025, 0.065)).coerceIn(4.0, 42.0) *
            if (Random.nextBoolean()) 1.0 else -1.0
        val nx = if (dist > 1.0) -dy / dist else 0.0
        val ny = if (dist > 1.0) dx / dist else 0.0
        val cx = (x1 + x2) / 2.0 + nx * curveAmp
        val cy = (y1 + y2) / 2.0 + ny * curveAmp

        val startMs = SystemClock.uptimeMillis()
        val downTime = if (activeDownTime > 0L) activeDownTime else startMs
        val stepInterval = dur.toLong() / steps.toLong()

        var allOk = true
        for (i in 1..steps) {
            val rawT = i.toDouble() / steps.toDouble()
            // Smoothstep / cubic ease-in-out
            val t = if (rawT < 0.5) 4.0 * rawT * rawT * rawT
            else 1.0 - Math.pow(-2.0 * rawT + 2.0, 3.0) / 2.0
            val oneMinusT = 1.0 - t
            val px = oneMinusT * oneMinusT * x1 + 2.0 * oneMinusT * t * cx + t * t * x2
            val py = oneMinusT * oneMinusT * y1 + 2.0 * oneMinusT * t * cy + t * t * y2

            val targetTime = startMs + i * stepInterval
            val wait = targetTime - SystemClock.uptimeMillis()
            if (wait > 0L) SystemClock.sleep(wait)

            val ok = if (ensureInjector()) {
                injectMotion(
                    MotionEvent.ACTION_MOVE,
                    downTime,
                    SystemClock.uptimeMillis(),
                    px.toFloat(),
                    py.toFloat()
                )
            } else {
                exec("input", "motionevent", "MOVE", px.roundToInt().toString(), py.roundToInt().toString())
            }
            if (!ok) allOk = false
        }
        return allOk
    }

    override fun keyEvent(keyCode: Int): Boolean =
        exec("input", "keyevent", keyCode.toString())

    override fun forceStop(packageName: String): Boolean {
        if (!packageName.matches(Regex("^[a-zA-Z0-9._]+$"))) return false
        return exec("am", "force-stop", packageName)
    }

    override fun captureToFd(fd: ParcelFileDescriptor?): Boolean {
        if (fd == null) return false
        return try {
            val process = ProcessBuilder("screencap").start()
            FileOutputStream(fd.fileDescriptor).use { out ->
                process.inputStream.copyTo(out, bufferSize = 64 * 1024)
                out.flush()
            }
            val finished = process.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return false
            }
            process.exitValue() == 0
        } catch (e: Exception) {
            Log.w(TAG, "captureToFd failed", e)
            false
        } finally {
            try {
                fd.close()
            } catch (_: Exception) {
            }
        }
    }

    @Synchronized
    private fun ensureInjector(): Boolean {
        if (injectorChecked) return injectMethod != null
        injectorChecked = true
        val candidates = listOf(
            "android.hardware.input.InputManagerGlobal",
            "android.hardware.input.InputManager"
        )
        for (className in candidates) {
            try {
                val clazz = Class.forName(className)
                val getInstance = clazz.getMethod("getInstance")
                val target = getInstance.invoke(null) ?: continue
                val method = clazz.getMethod(
                    "injectInputEvent",
                    android.view.InputEvent::class.java,
                    Int::class.javaPrimitiveType
                )
                injectorTarget = target
                injectMethod = method
                Log.i(TAG, "Direct InputEvent injector ready via $className")
                return true
            } catch (e: Throwable) {
                Log.d(TAG, "Injector unavailable via $className: ${e.message}")
            }
        }
        Log.w(TAG, "Falling back to `input` CLI for motion events")
        return false
    }

    private fun injectMotion(action: Int, downTime: Long, eventTime: Long, x: Float, y: Float): Boolean {
        val target = injectorTarget ?: return false
        val method = injectMethod ?: return false
        val pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else Random.nextFloat() * 0.25f + 0.65f
        val size = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else Random.nextFloat() * 0.15f + 0.35f
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            this.pressure = pressure
            this.size = size
        })
        val event = MotionEvent.obtain(
            downTime,
            eventTime,
            action,
            1,
            props,
            coords,
            0,
            0,
            1.0f,
            1.0f,
            0,
            0,
            InputDevice.SOURCE_TOUCHSCREEN,
            0
        )
        return try {
            // INJECT_INPUT_EVENT_MODE_WAIT_FOR_FINISH = 2
            val res = method.invoke(target, event, 2)
            (res as? Boolean) ?: true
        } catch (e: Throwable) {
            Log.w(TAG, "injectInputEvent failed", e)
            false
        } finally {
            event.recycle()
        }
    }

    private fun exec(vararg command: String): Boolean {
        return try {
            val process = ProcessBuilder(*command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return false
            }
            process.exitValue() == 0
        } catch (e: Exception) {
            Log.w(TAG, "ShellUserService exec failed: ${command.joinToString(" ")}", e)
            false
        }
    }

    companion object {
        private const val TAG = "RumbleBot-Shizuku"
        private val ALLOWED_MOTION_ACTIONS = setOf("DOWN", "MOVE", "UP", "CANCEL")
    }
}
