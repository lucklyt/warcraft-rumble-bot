package com.rumblebot.android.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.Button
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
}
