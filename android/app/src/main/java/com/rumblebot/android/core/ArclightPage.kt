package com.rumblebot.android.core

object ArclightPage {
    private val PROGRESS_REGEX = Regex("^[0-5]/5$")
    private val COIN_BONUS_REGEX = Regex("^\\+[46]0[0-9a-z金币]?$")

    private fun progress(t: TextSnapshot): String? =
        t.tokens.firstOrNull {
            it.confidence >= 0.25f &&
                TextZone.LOWER.contains(it.rect.midY, t.viewport) &&
                PROGRESS_REGEX.matches(TextSnapshot.cleaned(it.text))
        }?.let { TextSnapshot.cleaned(it.text) }

    fun hasMapMarkerColors(frame: Frame): Boolean {
        val a = frame.contentBounds
        var y = 12
        while (y <= 68) {
            var x = 2
            while (x <= 98) {
                val r = frame.red((a.minX + a.width * x / 100.0).toInt(), (a.minY + a.height * y / 100.0).toInt())
                val g = frame.green((a.minX + a.width * x / 100.0).toInt(), (a.minY + a.height * y / 100.0).toInt())
                val b = frame.blue((a.minX + a.width * x / 100.0).toInt(), (a.minY + a.height * y / 100.0).toInt())
                if (b > 95 && b > r * 1.3 && g > r * 1.2) return true
                x += 3
            }
            y += 3
        }
        return false
    }

    fun isComplete(t: TextSnapshot): Boolean = progress(t) == "5/5"

    fun matches(t: TextSnapshot, frame: Frame?): Boolean {
        if (!GameText.hasBack(t, TextZone.FOOTER)) return false
        if (t.hasAny(GameText.ARCLIGHT_KEYWORDS, zone = TextZone.CONTENT)) return true

        val surgeList = progress(t) != null && (t.hasAny(GameText.REWARD_WORD, zone = TextZone.CONTENT) || isComplete(t))
        val coinBonus = t.tokens.any {
            it.confidence >= 0.25f &&
                TextZone.CONTENT.contains(it.rect.midY, t.viewport) &&
                COIN_BONUS_REGEX.matches(TextSnapshot.cleaned(it.text))
        }
        if (!surgeList && !coinBonus) return false
        val f = frame ?: return false

        val area = f.contentBounds
        var blue = 0
        var samples = 0
        var y = 25
        while (y <= 80) {
            var x = 20
            while (x <= 80) {
                val px = (area.minX + area.width * x / 100.0).toInt()
                val py = (area.minY + area.height * y / 100.0).toInt()
                val r = f.red(px, py)
                val g = f.green(px, py)
                val b = f.blue(px, py)
                samples++
                if (b > 70 && b > r * 1.35 && b > g * 1.08) blue++
                x += 2
            }
            y += 2
        }
        return blue.toDouble() / samples.coerceAtLeast(1).toDouble() > 0.16
    }
}
