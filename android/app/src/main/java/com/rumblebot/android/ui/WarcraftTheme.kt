package com.rumblebot.android.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import androidx.annotation.DrawableRes
import com.rumblebot.android.R

/**
 * Shared Warcraft Rumble palette and sprite factories matching `native/Sources/WarcraftTheme.swift`.
 */
object WarcraftTheme {
    val BACKGROUND = Color.parseColor("#151622")
    val INSET = Color.parseColor("#1A1923")
    val STONE = Color.parseColor("#25232F")
    val BRASS = Color.parseColor("#D9AF67")
    val GOLD = Color.parseColor("#E8C980")
    val PARCHMENT = Color.parseColor("#FFF6E3")
    val TEXT_MAIN = Color.parseColor("#F4EEE2")
    val MUTED = Color.parseColor("#C1BDBA")
    val DIM = Color.parseColor("#AAA6A4")
    val INK = Color.parseColor("#171015")
    val ARC = Color.parseColor("#8BD2FF")
    val DANGER = Color.parseColor("#F47363")
    val SUCCESS = Color.parseColor("#94DB7A")

    fun panel(context: Context): Drawable =
        NineSliceDrawable.create(context, R.drawable.game_panel, slice = 25, edgeDp = 12f)

    fun panelInset(context: Context): Drawable =
        NineSliceDrawable.create(context, R.drawable.game_panel_inset, slice = 70, edgeDp = 10f)

    fun woodPanel(context: Context): Drawable =
        NineSliceDrawable.create(
            context,
            R.drawable.game_wood_panel,
            sliceTop = 82,
            sliceLeft = 42,
            sliceBottom = 40,
            sliceRight = 42,
            edgeTopDp = 26f,
            edgeLeftDp = 14f,
            edgeBottomDp = 14f,
            edgeRightDp = 14f
        )

    fun dialogWoodPanel(context: Context): Drawable =
        NineSliceDrawable.create(
            context,
            R.drawable.game_wood_panel,
            sliceTop = 82,
            sliceLeft = 42,
            sliceBottom = 40,
            sliceRight = 42,
            edgeTopDp = 46f,
            edgeLeftDp = 16f,
            edgeBottomDp = 16f,
            edgeRightDp = 16f
        )

    fun inputInset(context: Context): Drawable =
        NineSliceDrawable.create(context, R.drawable.game_input_inset, slice = 30, edgeDp = 6f)

    fun buttonDrawable(context: Context, @DrawableRes resId: Int, edgeDp: Float = 11f): Drawable {
        val normal = NineSliceDrawable.create(context, resId, slice = 38, edgeDp = edgeDp)
        val pressed = NineSliceDrawable.create(context, resId, slice = 38, edgeDp = edgeDp).apply {
            alpha = 205
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    fun styleButton(
        button: Button,
        @DrawableRes spriteRes: Int,
        textColor: Int = PARCHMENT,
        edgeDp: Float = 11f
    ) {
        button.backgroundTintList = null
        button.background = buttonDrawable(button.context, spriteRes, edgeDp)
        button.setTextColor(textColor)
        button.isAllCaps = false
        button.stateListAnimator = null
        button.setShadowLayer(3f, 0f, 2f, Color.argb(180, 0, 0, 0))
    }

    fun applyPanel(view: View) {
        view.background = panel(view.context)
    }

    fun applyPanelInset(view: View) {
        view.background = panelInset(view.context)
    }

    fun applyWoodPanel(view: View) {
        view.background = woodPanel(view.context)
    }

    fun applyInputInset(view: View) {
        view.background = inputInset(view.context)
    }

    fun showConfirmDialog(
        context: Context,
        title: String,
        message: String,
        confirmText: String = "确定",
        cancelText: String = "取消",
        @DrawableRes confirmSprite: Int = R.drawable.game_btn_red,
        onConfirm: () -> Unit
    ) {
        val view = LayoutInflater.from(context).inflate(R.layout.dialog_confirm, null)
        view.findViewById<View>(R.id.dialogRoot).background = dialogWoodPanel(context)
        applyPanelInset(view.findViewById(R.id.dialogBodyBox))

        val titleView = view.findViewById<TextView>(R.id.dialogTitle)
        val messageView = view.findViewById<TextView>(R.id.dialogMessage)
        val closeBtn = view.findViewById<ImageButton>(R.id.dialogClose)
        val cancelBtn = view.findViewById<Button>(R.id.dialogCancel)
        val confirmBtn = view.findViewById<Button>(R.id.dialogConfirm)

        titleView.text = title
        titleView.setTextColor(GOLD)
        messageView.text = message
        messageView.setTextColor(TEXT_MAIN)
        cancelBtn.text = cancelText
        confirmBtn.text = confirmText

        styleButton(cancelBtn, R.drawable.game_btn_neutral, PARCHMENT, edgeDp = 10f)
        styleButton(confirmBtn, confirmSprite, PARCHMENT, edgeDp = 10f)

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(view)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(0.62f)
            val width = (context.resources.displayMetrics.widthPixels * 0.88f).toInt()
                .coerceAtMost((420f * context.resources.displayMetrics.density).toInt())
            setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        }

        closeBtn.setOnClickListener { dialog.dismiss() }
        cancelBtn.setOnClickListener { dialog.dismiss() }
        confirmBtn.setOnClickListener {
            dialog.dismiss()
            onConfirm()
        }
        dialog.show()
    }
}
