package com.rumblebot.android.core

import android.content.res.AssetManager
import android.graphics.BitmapFactory
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class EnergyReading(
    val value: Int?,
    val confidence: Double,
    val method: String,
    val margin: Double,
    val bar: Int
)

/**
 * Classifies energy & hand card cost digits via 64x64 binary glyph Dice matching.
 * Mirrors `EnergyRecognizer` from `native/Core/CombatPerception.swift`.
 */
class EnergyRecognizer(private val templates: List<Pair<Int, ByteArray>>) {

    fun classify(frame: Frame, rect: RectD): Triple<Int?, Double, Double> {
        if (templates.isEmpty()) return Triple(null, 0.0, 0.0)
        val observed = glyph(frame, rect)
        val ranked = templates.map { (value, tpl) -> value to dice(observed, tpl) }
            .sortedByDescending { it.second }
        val best = ranked.firstOrNull()
        val score = best?.second ?: 0.0
        val second = ranked.getOrNull(1)?.second ?: 0.0
        val margin = score - second
        val value = if (score >= 0.85 && margin >= 0.035) best?.first else null
        return Triple(value, score, margin)
    }

    fun read(frame: Frame): EnergyReading {
        val hud = frame.combatHUD
            ?: return EnergyReading(null, 0.0, "hud-not-found", 0.0, 0)
        val (value, confidence, margin) = classify(frame, hud.energyBounds)
        return EnergyReading(
            value = value,
            confidence = confidence,
            method = if (value == null) "unknown" else "located-glyph",
            margin = margin,
            bar = barCount(frame, hud)
        )
    }

    fun cost(frame: Frame, rect: RectD): Pair<Int, Double>? {
        val (value, confidence, _) = classify(frame, rect)
        return if (value != null && value > 0) value to confidence else null
    }

    private fun barCount(frame: Frame, hud: CombatHUD): Int {
        val e = hud.energyBounds
        val region = RectD(e.maxX, e.minY, frame.contentBounds.maxX - e.maxX, e.height)
        val step = max(1, (e.height / 25.0).toInt())
        return min(
            10,
            PixelComponents.find(frame, region, step) { r, g, b ->
                r > 130.0 && g > 75.0 && b < 200.0 && r > g * 1.05 && r > b * 1.4
            }.count { it.rect.width > e.height * 0.25 && it.rect.height > e.height * 0.25 }
        )
    }

    companion object {
        fun fromAssets(assets: AssetManager, dir: String = "energy/digits"): EnergyRecognizer {
            val loaded = ArrayList<Pair<Int, ByteArray>>()
            for (n in 0..10) {
                try {
                    assets.open("$dir/$n.png").use { stream ->
                        val bitmap = BitmapFactory.decodeStream(stream) ?: return@use
                        val frame = Frame.fromBitmap(bitmap)
                        loaded.add(n to glyph(frame, frame.bounds))
                        bitmap.recycle()
                    }
                } catch (_: Exception) {
                    // Missing template digit is skipped gracefully.
                }
            }
            return EnergyRecognizer(loaded)
        }

        fun glyph(frame: Frame, rect: RectD): ByteArray {
            val r = rect.intersection(frame.bounds).integral()
            val xs = ArrayList<Int>()
            val ys = ArrayList<Int>()
            if (!r.isEmpty) {
                val yEnd = min(frame.height, r.maxY.toInt())
                val xEnd = min(frame.width, r.maxX.toInt())
                for (y in max(0, r.minY.toInt()) until yEnd) {
                    for (x in max(0, r.minX.toInt()) until xEnd) {
                        val cr = frame.red(x, y)
                        val cg = frame.green(x, y)
                        val cb = frame.blue(x, y)
                        val minC = min(cr, min(cg, cb))
                        val maxC = max(cr, max(cg, cb))
                        val isWhite = minC > 175 && maxC - minC < 70
                        // Support green discounted cost numerals (e.g. cost-reduction buffs / arclight modifiers).
                        val isDiscountGreen = cg > 155 && cg > cr * 1.18 && cg > cb * 1.18 && (cg - min(cr, cb)) > 45
                        if (isWhite || isDiscountGreen) {
                            xs.add(x)
                            ys.add(y)
                        }
                    }
                }
            }
            val result = ByteArray(64 * 64)
            if (xs.size <= 10) return result

            val minX = xs.min()
            val maxX = xs.max()
            val minY = ys.min()
            val maxY = ys.max()
            val w = (maxX - minX + 1).toDouble()
            val h = (maxY - minY + 1).toDouble()
            val scale = min(52.0 / w, 56.0 / h)
            val ox = (64.0 - w * scale) / 2.0
            val oy = (64.0 - h * scale) / 2.0

            val mask = HashSet<Int>(xs.size * 2)
            for (i in xs.indices) {
                mask.add(ys[i] * frame.width + xs[i])
            }
            for (y in 0 until 64) {
                val sy = minY + floor((y.toDouble() - oy) / scale).toInt()
                if (sy < minY || sy > maxY) continue
                for (x in 0 until 64) {
                    val sx = minX + floor((x.toDouble() - ox) / scale).toInt()
                    if (sx in minX..maxX && mask.contains(sy * frame.width + sx)) {
                        result[y * 64 + x] = 1
                    }
                }
            }
            return result
        }

        private fun dice(a: ByteArray, b: ByteArray): Double {
            var intersection = 0
            var count = 0
            for (i in a.indices) {
                val av = a[i].toInt()
                val bv = b[i].toInt()
                intersection += av and bv
                count += av + bv
            }
            return if (count > 20) 2.0 * intersection.toDouble() / count.toDouble() else 0.0
        }
    }
}

enum class CardAvailability {
    READY, UNAFFORDABLE, UNCERTAIN, EMPTY
}

enum class CardRole(val label: String) {
    MINER("矿工"),
    TANK("坦克"),
    MELEE("近战"),
    RANGED("远程"),
    FLYING("飞行"),
    UNBOUND("空降"),
    SPELL("法术")
}

data class CardReading(
    val slot: Int,
    val cost: Int?,
    val availability: CardAvailability,
    val saturation: Double,
    val goldenBase: Double,
    val reason: String,
    val center: PointD,
    val artwork: RectD,
    val role: CardRole = CardRole.RANGED
)

class CardRecognizer(private val glyphs: EnergyRecognizer?) {
    fun read(frame: Frame, energy: Int?): List<CardReading> {
        val hud = frame.combatHUD ?: return emptyList()
        return hud.slots.mapIndexed { slot, geometry ->
            val cost = glyphs?.cost(frame, geometry.costBounds)?.first
            val art = geometry.artwork
            val base = geometry.base

            var saturated = 0
            var bright = 0
            var samples = 0
            val artStepY = max(1, (art.height / 25.0).toInt())
            val artStepX = max(1, (art.width / 25.0).toInt())
            var y = art.minY.toInt()
            while (y < art.maxY.toInt()) {
                var x = art.minX.toInt()
                while (x < art.maxX.toInt()) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    val maxV = max(r, max(g, b))
                    val minV = min(r, min(g, b))
                    if (maxV > 70 && (maxV - minV).toDouble() / max(1, maxV).toDouble() > 0.27) {
                        saturated++
                    }
                    if (maxV > 80) bright++
                    samples++
                    x += artStepX
                }
                y += artStepY
            }

            var gold = 0
            var baseSamples = 0
            val baseStepY = max(1, (base.height / 12.0).toInt())
            val baseStepX = max(1, (base.width / 30.0).toInt())
            y = base.minY.toInt()
            while (y < base.maxY.toInt()) {
                var x = base.minX.toInt()
                while (x < base.maxX.toInt()) {
                    if (abs(x.toDouble() - base.midX) > base.width * 0.25) {
                        val r = frame.red(x, y).toDouble()
                        val g = frame.green(x, y).toDouble()
                        val b = frame.blue(x, y).toDouble()
                        if (r > 115.0 && g > 60.0 && r > b * 1.55 && g > b * 1.12) gold++
                        baseSamples++
                    }
                    x += baseStepX
                }
                y += baseStepY
            }

            val saturation = saturated.toDouble() / max(1, samples).toDouble()
            val golden = gold.toDouble() / max(1, baseSamples).toDouble()
            val brightness = bright.toDouble() / max(1, samples).toDouble()

            val (availability, reason) = when {
                cost == null && brightness < 0.10 ->
                    CardAvailability.EMPTY to "槽位为空或抽牌动画中"
                energy != null && cost != null && energy < cost ->
                    CardAvailability.UNAFFORDABLE to "能量 $energy < 费用 $cost"
                energy != null && energy > 0 && cost != null && (golden > 0.12 || saturation > 0.10) ->
                    CardAvailability.READY to "能量与实际卡牌着色一致"
                else ->
                    CardAvailability.UNCERTAIN to "缺少费用、能量或可用状态证据"
            }

            val role = when {
                cost == 1 && !hasRightTalentBox(frame, geometry.costBounds) -> CardRole.MINER
                cost != null && cost >= 4 -> CardRole.TANK
                else -> CardRole.RANGED
            }

            CardReading(
                slot = slot,
                cost = cost,
                availability = availability,
                saturation = saturation,
                goldenBase = golden,
                reason = reason,
                center = geometry.center,
                artwork = art,
                role = role
            )
        }
    }

    internal fun hasRightTalentBox(frame: Frame, costBounds: RectD): Boolean {
        val x0 = (costBounds.maxX + costBounds.height * 0.28).toInt().coerceAtLeast(0)
        val x1 = (costBounds.maxX + costBounds.height * 1.32).toInt().coerceAtMost(frame.width)
        val y0 = costBounds.minY.toInt().coerceAtLeast(0)
        val y1 = costBounds.maxY.toInt().coerceAtMost(frame.height)
        if (x1 <= x0 || y1 <= y0) return false
        var dark = 0
        var colorful = 0
        var samples = 0
        var y = y0
        while (y < y1) {
            var x = x0
            while (x < x1) {
                val r = frame.red(x, y)
                val g = frame.green(x, y)
                val b = frame.blue(x, y)
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                samples++
                if (mx < 52) dark++
                else if (mx > 90 && mx - mn > 42) colorful++
                x += 2
            }
            y += 2
        }
        return samples > 0 &&
            (dark.toDouble() / samples.toDouble() >= 0.08 || colorful.toDouble() / samples.toDouble() >= 0.12)
    }
}

/**
 * Strict 0 -> 1 -> 2 -> 3 deployment rotation with energy waiting.
 * Mirrors `DeploymentPolicy` from `native/Core/CombatPerception.swift`.
 */
class DeploymentPolicy {
    var currentSlot: Int = 0
        private set

    fun choose(readings: List<CardReading>): CardReading? =
        readings.firstOrNull { it.slot == currentSlot && it.availability == CardAvailability.READY }

    fun didSendDrag(slot: Int) {
        if (slot != currentSlot) return
        currentSlot = (currentSlot + 1) % 4
    }

    fun rewindTo(slot: Int) {
        currentSlot = slot.coerceIn(0, 3)
    }

    fun reset() {
        currentSlot = 0
    }
}
