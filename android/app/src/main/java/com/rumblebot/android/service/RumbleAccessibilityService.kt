package com.rumblebot.android.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import com.rumblebot.android.core.PointD
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.math.hypot
import kotlin.random.Random

/**
 * AccessibilityService providing gesture injection (tap, swipe, and split drag-hold-release)
 * without requiring root or PC ADB.
 */
class RumbleAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        onConnectionChanged?.invoke(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: Warcraft Rumble is a Unity game with no semantic node tree.
    }

    override fun onInterrupt() {
        // No ongoing speech or feedback to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            onConnectionChanged?.invoke(false)
        }
        super.onDestroy()
    }

    suspend fun tap(point: PointD, durationMs: Long = 60L): Boolean {
        val path = Path().apply {
            moveTo(point.x.toFloat(), point.y.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        return dispatch(GestureDescription.Builder().addStroke(stroke).build())
    }

    private fun curvedPath(from: PointD, to: PointD): Path {
        val dx = to.x - from.x
        val dy = to.y - from.y
        val dist = hypot(dx, dy)
        val path = Path()
        path.moveTo(from.x.toFloat(), from.y.toFloat())
        if (dist > 30.0) {
            val amp = (dist * Random.nextDouble(0.025, 0.065)).coerceIn(4.0, 38.0) *
                if (Random.nextBoolean()) 1.0 else -1.0
            val nx = -dy / dist
            val ny = dx / dist
            val cx = (from.x + to.x) / 2.0 + nx * amp
            val cy = (from.y + to.y) / 2.0 + ny * amp
            path.quadTo(cx.toFloat(), cy.toFloat(), to.x.toFloat(), to.y.toFloat())
        } else {
            path.lineTo(to.x.toFloat(), to.y.toFloat())
        }
        return path
    }

    suspend fun swipe(from: PointD, to: PointD, durationMs: Long = 220L): Boolean {
        val stroke = GestureDescription.StrokeDescription(curvedPath(from, to), 0L, durationMs)
        return dispatch(GestureDescription.Builder().addStroke(stroke).build())
    }

    /**
     * Begins a held drag gesture from [from] to [lift] and keeps the finger down
     * via `willContinue = true`, allowing the engine to capture the placement overlay.
     */
    suspend fun dragHold(
        from: PointD,
        lift: PointD,
        durationMs: Long = 180L
    ): GestureDescription.StrokeDescription? {
        val stroke = GestureDescription.StrokeDescription(curvedPath(from, lift), 0L, durationMs, true)
        val ok = dispatch(GestureDescription.Builder().addStroke(stroke).build())
        return if (ok) stroke else null
    }

    /**
     * Continues a held [stroke] from [current] to [target] and releases the finger.
     */
    suspend fun releaseDrag(
        stroke: GestureDescription.StrokeDescription,
        current: PointD,
        target: PointD,
        durationMs: Long = 140L
    ): Boolean {
        val cont = stroke.continueStroke(curvedPath(current, target), 0L, durationMs, false)
        return dispatch(GestureDescription.Builder().addStroke(cont).build())
    }

    private val dispatchMutex = Mutex()

    private suspend fun dispatch(gesture: GestureDescription, timeoutMs: Long = 1500L): Boolean =
        dispatchMutex.withLock {
            val result = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { continuation ->
                    val dispatched = dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                Log.d(TAG, "Gesture onCompleted")
                                if (continuation.isActive) continuation.resume(true)
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                Log.w(TAG, "Gesture onCancelled")
                                if (continuation.isActive) continuation.resume(false)
                            }
                        },
                        null
                    )
                    Log.d(TAG, "dispatchGesture returned=$dispatched")
                    if (!dispatched && continuation.isActive) {
                        continuation.resume(false)
                    }
                }
            }
            if (result == null) {
                Log.w(TAG, "Gesture callback timed out after ${timeoutMs}ms")
                delay(120L)
                return@withLock false
            }
            if (!result) {
                // Allow Android's accessibility gesture dispatcher to reset after cancellation.
                delay(120L)
            }
            result
        }

    companion object {
        private const val TAG = "RumbleBot"

        @Volatile
        var instance: RumbleAccessibilityService? = null
            private set

        @Volatile
        var onConnectionChanged: ((Boolean) -> Unit)? = null

        val isConnected: Boolean get() = instance != null
    }
}
