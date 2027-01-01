package com.rumblebot.android.core

import kotlin.math.abs
import kotlin.math.max

class BattleStartDetector {

    /**
     * Sub-millisecond pixel pre-screen for the centered yellow circular "开始" button
     * shown right before a battle begins. Returns its bounding box for a tiny cropped
     * OCR confirmation instead of running full-screen OCR every poll cycle.
     */
    fun findCandidateDisc(frame: Frame): RectD? {
        val c = frame.contentBounds
        val search = RectD(
            c.minX + c.width * 0.28,
            c.minY + c.height * 0.64,
            c.width * 0.44,
            c.height * 0.34
        )
        val step = max(3, (c.width / 220.0).toInt())
        val components = PixelComponents.find(frame, search, step) { r, g, b ->
            r > 180.0 && g > 130.0 && b < 120.0 && r > b * 1.9
        }
        return components
            .filter { comp ->
                val r = comp.rect
                val aspect = if (r.height > 0.0) r.width / r.height else 0.0
                val fill = (comp.count * step * step).toDouble() / max(1.0, r.width * r.height)
                r.width in (c.width * 0.10)..(c.width * 0.38) &&
                    r.height in (c.width * 0.08)..(c.width * 0.36) &&
                    aspect in 0.45..1.80 &&
                    abs(r.midX - c.midX) < c.width * 0.18 &&
                    fill >= 0.25
            }
            .maxByOrNull { it.count }
            ?.rect
    }

    fun findStrictDisc(frame: Frame): RectD? {
        val c = frame.contentBounds
        val search = RectD(
            c.minX + c.width * 0.28,
            c.minY + c.height * 0.64,
            c.width * 0.44,
            c.height * 0.34
        )
        val step = max(3, (c.width / 220.0).toInt())
        val components = PixelComponents.find(frame, search, step) { r, g, b ->
            r > 180.0 && g > 130.0 && b < 120.0 && r > b * 1.9
        }
        return components
            .filter { comp ->
                val r = comp.rect
                val aspect = if (r.height > 0.0) r.width / r.height else 0.0
                val fill = (comp.count * step * step).toDouble() / max(1.0, r.width * r.height)
                r.width in (c.width * 0.12)..(c.width * 0.38) &&
                    r.height in (c.width * 0.09)..(c.width * 0.36) &&
                    aspect in 0.65..1.55 &&
                    abs(r.midX - c.midX) < c.width * 0.12 &&
                    r.midY >= c.minY + c.height * 0.72 &&
                    fill >= 0.35
            }
            .maxByOrNull { it.count }
            ?.rect
    }

    fun find(frame: Frame, text: TextSnapshot, templates: TemplateLibrary): TemplateMatch? {
        if (AutomationEngine.eventList(text) ||
            GameText.hasBack(text, TextZone.FOOTER) ||
            text.hasAny(listOf("奖励任务", "bonusquest", "时间剩余", "timeremaining")) ||
            GameText.isQuestSelectionHint(text)
        ) {
            return null
        }

        val candidates = text.tokens.filter {
            it.confidence >= 0.05f &&
                GameText.isBattleStartLabel(it.text) &&
                TextZone.LOWER.contains(it.rect.midY, text.viewport)
        }

        val content = frame.contentBounds
        for (token in candidates) {
            val r = token.rect
            if (r.width <= 0.0 || r.height <= 0.0) continue

            // Fast path (< 1ms): the pre-battle Start button is a large centered
            // yellow circular disc around the "开始" label.
            val centered = abs(r.midX - content.midX) < content.width * 0.22
            if (centered) {
                val yellowRatio = yellowDiscRatio(frame, r)
                if (yellowRatio >= 0.28) {
                    return TemplateMatch(score = 0.99, center = token.center)
                }
            }

            // Fallback: original template check around OCR text.
            val region = RectD(
                r.midX - r.width * 2.0,
                r.midY - r.height * 3.0,
                r.width * 4.0,
                r.height * 6.0
            ).intersection(content)

            val match = templates.match(
                name = "combat/battle-start.png",
                frame = frame,
                region = region,
                threshold = 0.86,
                objectWidth = (r.width * 1.9)..(r.width * 3.1)
            )
            if (match != null &&
                abs(match.center.x - r.midX) < r.width * 0.6 &&
                abs(match.center.y - r.midY) < r.height * 1.2
            ) {
                return match
            }
        }
        return null
    }

    private fun yellowDiscRatio(frame: Frame, tokenRect: RectD): Double {
        val ring = tokenRect.insetBy(-tokenRect.width * 0.65, -tokenRect.height * 0.85)
            .intersection(frame.contentBounds)
        if (ring.isEmpty) return 0.0
        val step = max(2, (tokenRect.height / 10.0).toInt())
        var yellow = 0
        var samples = 0
        var y = ring.minY.toInt()
        while (y < ring.maxY.toInt()) {
            var x = ring.minX.toInt()
            while (x < ring.maxX.toInt()) {
                val r = frame.red(x, y)
                val g = frame.green(x, y)
                val b = frame.blue(x, y)
                if (r > 180 && g > 130 && b < 120 && r > b * 1.9) {
                    yellow++
                }
                samples++
                x += step
            }
            y += step
        }
        return yellow.toDouble() / max(1, samples).toDouble()
    }
}
