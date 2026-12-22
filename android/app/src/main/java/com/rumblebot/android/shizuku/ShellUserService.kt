package com.rumblebot.android.shizuku

import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs inside Shizuku's privileged shell process (ADB uid 2000).
 * Executes `input` and raw `screencap` commands cleanly without requiring root,
 * a PC, or MediaProjection screen-recording consent.
 */
class ShellUserService : IShellService.Stub() {

    override fun destroy() {
        exitProcess(0)
    }

    override fun tap(x: Int, y: Int): Boolean =
        exec("input", "tap", x.toString(), y.toString())

    override fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int): Boolean =
        exec("input", "swipe", x1.toString(), y1.toString(), x2.toString(), y2.toString(), durationMs.coerceAtLeast(1).toString())

    override fun motionEvent(action: String, x: Int, y: Int): Boolean {
        if (action !in ALLOWED_MOTION_ACTIONS) return false
        return exec("input", "motionevent", action, x.toString(), y.toString())
    }

    override fun keyEvent(keyCode: Int): Boolean =
        exec("input", "keyevent", keyCode.toString())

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
