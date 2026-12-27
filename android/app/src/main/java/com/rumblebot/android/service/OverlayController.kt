package com.rumblebot.android.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import com.rumblebot.android.R
import com.rumblebot.android.core.EngineSnapshot
import com.rumblebot.android.core.RectD
import com.rumblebot.android.ui.WarcraftTheme
import kotlin.math.abs

/**
 * Compact Warcraft-styled floating overlay:
 * - Collapsed: sleek crest medallion floating bubble with live status dot.
 * - Expanded: compact stone-framed mini HUD card with stats and gold/red action button.
 */
class OverlayController(
    private val context: Context,
    private val onToggleRun: () -> Unit,
    private val onClose: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var rootContainer: FrameLayout? = null
    private var bubbleView: FrameLayout? = null
    private var bubbleRing: GradientDrawable? = null
    private var bubbleDot: View? = null
    private var panelView: LinearLayout? = null
    private var statusText: TextView? = null
    private var statsText: TextView? = null
    private var toggleButton: AppCompatButton? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var expanded: Boolean = false
    private var lastSnapshot: EngineSnapshot = EngineSnapshot()

    fun show() {
        mainHandler.post {
            if (rootContainer != null) return@post

            val d = context.resources.displayMetrics.density
            fun dp(v: Float) = (v * d).toInt()

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(12f)
                y = dp(120f)
            }
            layoutParams = params

            val root = FrameLayout(context)

            // --- Collapsed floating shield icon bubble ---
            val ring = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(0f), Color.TRANSPARENT)
            }
            bubbleRing = ring

            val bubble = FrameLayout(context).apply {
                background = ring
                elevation = dp(6f).toFloat()
                layoutParams = FrameLayout.LayoutParams(dp(56f), dp(56f))
            }

            val icon = ImageView(context).apply {
                setImageResource(R.drawable.game_app_icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = FrameLayout.LayoutParams(dp(52f), dp(52f), Gravity.CENTER)
            }

            val dot = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(WarcraftTheme.MUTED)
                    setStroke(dp(2f), Color.parseColor("#151622"))
                }
                layoutParams = FrameLayout.LayoutParams(dp(13f), dp(13f), Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = dp(3f)
                    bottomMargin = dp(3f)
                }
            }
            bubbleDot = dot

            bubble.addView(icon)
            bubble.addView(dot)
            attachDragListener(bubble, params, onClick = { setExpanded(true) })
            bubbleView = bubble

            // --- Expanded compact stone panel ---
            val panel = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = WarcraftTheme.panel(context)
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                visibility = View.GONE
            }

            val topRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val miniIcon = ImageView(context).apply {
                setImageResource(R.drawable.game_app_icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(26f), dp(26f)).apply {
                    marginEnd = dp(7f)
                }
                setOnClickListener { setExpanded(false) }
            }

            val tv = TextView(context).apply {
                text = "待机"
                setTextColor(WarcraftTheme.PARCHMENT)
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                setShadowLayer(2f, 0f, 1.5f, Color.argb(200, 0, 0, 0))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            statusText = tv

            val btnCollapse = TextView(context).apply {
                text = "—"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(WarcraftTheme.GOLD)
                setPadding(dp(10f), dp(2f), dp(6f), dp(2f))
                setOnClickListener { setExpanded(false) }
            }

            val btnClose = ImageView(context).apply {
                setImageResource(R.drawable.game_close)
                scaleType = ImageView.ScaleType.FIT_CENTER
                layoutParams = LinearLayout.LayoutParams(dp(22f), dp(22f)).apply {
                    marginStart = dp(4f)
                }
                setOnClickListener { onClose() }
            }

            topRow.addView(miniIcon)
            topRow.addView(tv)
            topRow.addView(btnCollapse)
            topRow.addView(btnClose)

            val bottomRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(8f)
                }
            }

            val tvStats = TextView(context).apply {
                text = "0场 · 胜0 负0 · 00:00"
                setTextColor(WarcraftTheme.GOLD)
                textSize = 10f
                maxLines = 1
                setShadowLayer(2f, 0f, 1f, Color.argb(200, 0, 0, 0))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10f)
                }
            }
            statsText = tvStats

            val btnToggle = AppCompatButton(context).apply {
                text = "开始"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                minHeight = 0
                minimumHeight = 0
                minWidth = dp(64f)
                minimumWidth = dp(64f)
                setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
                WarcraftTheme.styleButton(this, R.drawable.game_btn_gold, WarcraftTheme.PARCHMENT, edgeDp = 7f)
                setOnClickListener { onToggleRun() }
            }
            toggleButton = btnToggle

            bottomRow.addView(tvStats)
            bottomRow.addView(btnToggle)

            panel.addView(topRow)
            panel.addView(bottomRow)
            panel.minimumWidth = dp(240f)
            attachDragListener(panel, params, onClick = null)
            panelView = panel

            root.addView(bubble)
            root.addView(panel)
            root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateScreenBounds() }
            rootContainer = root
            windowManager.addView(root, params)
            updateScreenBounds()
            applySnapshot(lastSnapshot)
        }
    }

    private fun updateScreenBounds() {
        val root = rootContainer ?: run {
            currentScreenBounds = null
            return
        }
        val params = layoutParams
        val w = root.width.takeIf { it > 0 } ?: params?.width?.takeIf { it > 0 } ?: 0
        val h = root.height.takeIf { it > 0 } ?: params?.height?.takeIf { it > 0 } ?: 0
        if (w <= 0 || h <= 0) {
            currentScreenBounds = null
            return
        }
        val loc = IntArray(2)
        root.getLocationOnScreen(loc)
        val x = if (loc[0] != 0 || loc[1] != 0) loc[0] else (params?.x ?: 0)
        val y = if (loc[0] != 0 || loc[1] != 0) loc[1] else (params?.y ?: 0)
        currentScreenBounds = RectD(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())
    }

    private fun setExpanded(expand: Boolean) {
        expanded = expand
        bubbleView?.visibility = if (expand) View.GONE else View.VISIBLE
        panelView?.visibility = if (expand) View.VISIBLE else View.GONE
        val root = rootContainer ?: return
        val params = layoutParams ?: return
        try {
            windowManager.updateViewLayout(root, params)
        } catch (_: IllegalArgumentException) {
        }
        root.post { updateScreenBounds() }
    }

    fun updateSnapshot(snapshot: EngineSnapshot) {
        lastSnapshot = snapshot
        mainHandler.post { applySnapshot(snapshot) }
    }

    private fun applySnapshot(snapshot: EngineSnapshot) {
        (bubbleDot?.background as? GradientDrawable)?.setColor(
            if (snapshot.running) WarcraftTheme.SUCCESS else WarcraftTheme.MUTED
        )

        val energyLabel = snapshot.energy?.let { "⚡$it " } ?: ""
        statusText?.text = "${energyLabel}${snapshot.status}"
        val st = snapshot.statistics
        statsText?.text = "${st.total}场 · 胜${st.winsCompact} 负${st.lossesCompact} · ${st.elapsedText}"
        toggleButton?.let { btn ->
            btn.text = if (snapshot.running) "停止" else "开始"
            WarcraftTheme.styleButton(
                btn,
                if (snapshot.running) R.drawable.game_btn_red else R.drawable.game_btn_gold,
                WarcraftTheme.PARCHMENT,
                edgeDp = 7f
            )
        }
    }

    fun dismiss() {
        mainHandler.post {
            rootContainer?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: IllegalArgumentException) {
                }
            }
            rootContainer = null
            bubbleView = null
            bubbleRing = null
            bubbleDot = null
            panelView = null
            statusText = null
            statsText = null
            toggleButton = null
            layoutParams = null
            currentScreenBounds = null
        }
    }

    private fun attachDragListener(
        view: View,
        params: WindowManager.LayoutParams,
        onClick: (() -> Unit)?
    ) {
        var initialX = 0
        var initialY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        view.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > 8f || abs(dy) > 8f) {
                        dragging = true
                        params.x = initialX + dx.toInt()
                        params.y = initialY + dy.toInt()
                        rootContainer?.let {
                            try {
                                windowManager.updateViewLayout(it, params)
                            } catch (_: IllegalArgumentException) {
                            }
                            updateScreenBounds()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) onClick?.invoke()
                    true
                }
                else -> false
            }
        }
    }

    companion object {
        @Volatile
        var currentScreenBounds: RectD? = null
    }
}
