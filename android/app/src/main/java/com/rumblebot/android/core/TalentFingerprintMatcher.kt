package com.rumblebot.android.core

import android.content.res.AssetManager
import android.util.Log
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.sqrt

data class IdentifiedCard(
    val slug: String,
    val nameZh: String,
    val talentNameZh: String,
    val role: CardRole,
    val score: Double,
    val expectedCost: Int
)

/**
 * Matches the square talent icon right next to a hand card's cost shield against
 * a compact offline-generated binary table (`talent_fingerprints.bin`, 277 talents, ~128 KB).
 * Zero PNG assets are bundled in the APK and matching runs in <0.5ms using reused FloatArrays.
 */
class TalentFingerprintMatcher private constructor(
    private val gridSize: Int,
    private val entries: List<Entry>,
    private val koboldStatue: KoboldStatueTemplate? = null
) {
    private class Entry(
        val slug: String,
        val nameZh: String,
        val talentNameZh: String,
        val cost: Int,
        val role: CardRole,
        val vector: FloatArray
    )

    class KoboldStatueTemplate(
        val gridSize: Int,
        val mag: FloatArray,
        val gxgy: FloatArray
    )

    private val vecLen = gridSize * gridSize * 3
    private val queryBuf = FloatArray(vecLen)

    val entryCount: Int get() = entries.size
    val hasKoboldStatue: Boolean get() = koboldStatue != null

    fun findBySlug(slug: String): CardRole? = entries.firstOrNull { it.slug == slug }?.role

    fun match(frame: Frame, costBounds: RectD, observedCost: Int? = null): IdentifiedCard? {
        if (entries.isEmpty()) return null
        val dh = costBounds.height
        if (dh < 10.0) return null
        val cx = costBounds.midX
        val cy = costBounds.midY

        var bestEntry: Entry? = null
        var bestRawScore = -1.0f
        var bestRankedScore = -1.0f

        for (dxF in DX_FACTORS) {
            for (dyF in DY_FACTORS) {
                for (szF in SZ_FACTORS) {
                    val bsz = dh * szF
                    val bx = cx + dh * dxF - bsz / 2.0
                    val by = cy + dh * dyF - bsz / 2.0
                    if (bx < 0.0 || by < 0.0 || bx + bsz >= frame.width || by + bsz >= frame.height) continue

                    if (!extractNormalizedQuery(frame, bx, by, bsz)) continue

                    for (entry in entries) {
                        val raw = dot(queryBuf, entry.vector)
                        val bonus = if (observedCost != null && entry.cost == observedCost) COST_TIE_BONUS else 0.0f
                        val ranked = raw + bonus
                        if (ranked > bestRankedScore) {
                            bestRankedScore = ranked
                            bestRawScore = raw
                            bestEntry = entry
                        }
                    }
                }
            }
        }

        val hit = bestEntry ?: return null
        if (bestRawScore < MIN_COSINE_SCORE) return null
        return IdentifiedCard(
            slug = hit.slug,
            nameZh = hit.nameZh,
            talentNameZh = hit.talentNameZh,
            role = hit.role,
            score = bestRawScore.toDouble(),
            expectedCost = hit.cost
        )
    }

    /**
     * Skin-agnostic gradient-magnitude + signed-gradient matcher against the official
     * Kobold Miner statue silhouette (`kobold_statue.bin`, 776 bytes).
     * Separates untalented Kobold Miner (default OR custom skins) from other untalented 1-cost minis.
     */
    fun matchKoboldStatue(frame: Frame, costBounds: RectD): IdentifiedCard? {
        val tmpl = koboldStatue ?: return null
        val dh = costBounds.height
        if (dh < 10.0) return null
        val cx = costBounds.midX
        val cy = costBounds.midY
        val g = tmpl.gridSize
        val gs = g + 2
        val luma = FloatArray(gs * gs)
        val mag = FloatArray(g * g)
        val gxgy = FloatArray(g * g * 2)
        var bestScore = -1.0f

        for (dxF in KOBOLD_DX_FACTORS) {
            for (dyF in KOBOLD_DY_FACTORS) {
                for (hF in KOBOLD_H_FACTORS) {
                    val bh = dh * hF
                    val bw = bh * KOBOLD_ASPECT
                    val bx = cx + dh * dxF - bw / 2.0
                    val by = cy + dh * dyF - bh
                    if (bx < 0.0 || by < 0.0 || bx + bw >= frame.width || by + bh >= frame.height) continue

                    val cellX = bw / gs.toDouble()
                    val cellY = bh / gs.toDouble()
                    for (gy in 0 until gs) {
                        val ya = (by + gy * cellY).toInt().coerceIn(0, frame.height - 1)
                        val yb = (by + (gy + 1) * cellY).toInt().coerceIn(ya, frame.height - 1)
                        for (gx in 0 until gs) {
                            val xa = (bx + gx * cellX).toInt().coerceIn(0, frame.width - 1)
                            val xb = (bx + (gx + 1) * cellX).toInt().coerceIn(xa, frame.width - 1)
                            var acc = 0.0
                            var cnt = 0
                            var py = ya
                            while (py <= yb) {
                                var px = xa
                                while (px <= xb) {
                                    acc += 0.299 * frame.red(px, py) + 0.587 * frame.green(px, py) + 0.114 * frame.blue(px, py)
                                    cnt++
                                    px++
                                }
                                py++
                            }
                            luma[gy * gs + gx] = if (cnt > 0) (acc / cnt).toFloat() else 0.0f
                        }
                    }

                    val n = g * g
                    for (y in 0 until g) {
                        for (x in 0 until g) {
                            val i = y * g + x
                            val gxV = luma[(y + 1) * gs + (x + 2)] - luma[(y + 1) * gs + x]
                            val gyV = luma[(y + 2) * gs + (x + 1)] - luma[y * gs + (x + 1)]
                            mag[i] = sqrt(gxV * gxV + gyV * gyV)
                            gxgy[i] = gxV
                            gxgy[n + i] = gyV
                        }
                    }
                    if (!zeroMeanNormalize(mag) || !zeroMeanNormalize(gxgy)) continue
                    val score = 0.5f * dot(mag, tmpl.mag) + 0.5f * dot(gxgy, tmpl.gxgy)
                    if (score > bestScore) bestScore = score
                }
            }
        }

        if (bestScore < MIN_KOBOLD_STATUE_SCORE) return null
        return IdentifiedCard(
            slug = "kobold-miner",
            nameZh = "狗头人矿工",
            talentNameZh = "雕像匹配",
            role = CardRole.MINER,
            score = bestScore.toDouble(),
            expectedCost = 1
        )
    }

    private fun zeroMeanNormalize(vec: FloatArray): Boolean {
        var sum = 0.0
        for (v in vec) sum += v
        val mean = (sum / vec.size.toDouble()).toFloat()
        var normSq = 0.0
        for (i in vec.indices) {
            val d = vec[i] - mean
            vec[i] = d
            normSq += (d * d).toDouble()
        }
        if (normSq < 1e-4) return false
        val inv = (1.0 / (sqrt(normSq) + 1e-6)).toFloat()
        for (i in vec.indices) vec[i] *= inv
        return true
    }

    private fun extractNormalizedQuery(frame: Frame, bx: Double, by: Double, bsz: Double): Boolean {
        val g = gridSize
        val cell = bsz / g.toDouble()
        var sum = 0.0
        var idx = 0
        // Area-averaged (2x2 sub-sample per cell) downsampling matches PIL BILINEAR
        // and prevents thin dark outlines (Thrall wolves / Troll mask / Bats) from aliasing.
        for (gy in 0 until g) {
            val yStart = by + gy * cell
            for (gx in 0 until g) {
                val xStart = bx + gx * cell
                var rAcc = 0.0
                var gAcc = 0.0
                var bAcc = 0.0
                var samples = 0
                val x0 = xStart.toInt().coerceIn(0, frame.width - 1)
                val x1 = (xStart + cell).toInt().coerceIn(x0, frame.width - 1)
                val y0 = yStart.toInt().coerceIn(0, frame.height - 1)
                val y1 = (yStart + cell).toInt().coerceIn(y0, frame.height - 1)
                var py = y0
                while (py <= y1) {
                    var px = x0
                    while (px <= x1) {
                        rAcc += frame.red(px, py)
                        gAcc += frame.green(px, py)
                        bAcc += frame.blue(px, py)
                        samples++
                        px++
                    }
                    py++
                }
                val inv = if (samples > 0) (1.0 / samples.toDouble()).toFloat() else 0.0f
                val r = rAcc.toFloat() * inv
                val gr = gAcc.toFloat() * inv
                val bl = bAcc.toFloat() * inv
                queryBuf[idx++] = r
                queryBuf[idx++] = gr
                queryBuf[idx++] = bl
                sum += (r + gr + bl)
            }
        }

        val mean = (sum / vecLen.toDouble()).toFloat()
        var normSq = 0.0
        for (i in 0 until vecLen) {
            val d = queryBuf[i] - mean
            queryBuf[i] = d
            normSq += (d * d).toDouble()
        }
        val std = sqrt(normSq / vecLen.toDouble())
        if (std < MIN_STD) return false
        val invNorm = (1.0 / (sqrt(normSq) + 1e-6)).toFloat()
        for (i in 0 until vecLen) {
            queryBuf[i] *= invNorm
        }
        return true
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var acc = 0.0f
        for (i in a.indices) {
            acc += a[i] * b[i]
        }
        return acc
    }

    companion object {
        private const val TAG = "RumbleBot"
        private const val DEFAULT_ASSET = "combat/talent_fingerprints.bin"
        private const val KOBOLD_STATUE_ASSET = "combat/kobold_statue.bin"
        private const val MIN_STD = 16.0
        private const val MIN_COSINE_SCORE = 0.72f
        private const val MIN_KOBOLD_STATUE_SCORE = 0.45f
        private const val COST_TIE_BONUS = 0.03f
        private const val KOBOLD_ASPECT = 215.0 / 254.0

        private val DX_FACTORS = doubleArrayOf(1.62, 1.72, 1.82)
        private val DY_FACTORS = doubleArrayOf(-0.18, -0.12, -0.06)
        private val SZ_FACTORS = doubleArrayOf(0.84, 0.92, 1.00)

        private val KOBOLD_DX_FACTORS = doubleArrayOf(-0.12, 0.0, 0.12)
        private val KOBOLD_DY_FACTORS = doubleArrayOf(-0.80, -0.65, -0.50)
        private val KOBOLD_H_FACTORS = doubleArrayOf(4.10, 4.45, 4.80)

        fun fromAssets(assets: AssetManager, path: String = DEFAULT_ASSET): TalentFingerprintMatcher? =
            try {
                val kobold = try {
                    assets.open(KOBOLD_STATUE_ASSET).use { loadKoboldStatue(it) }
                } catch (e: Exception) {
                    Log.w(TAG, "Optional $KOBOLD_STATUE_ASSET not loaded: ${e.message}")
                    null
                }
                assets.open(path).use { stream -> fromStream(stream, kobold) }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load $path: ${e.message}")
                null
            }

        fun loadKoboldStatue(input: InputStream): KoboldStatueTemplate {
            val dis = DataInputStream(BufferedInputStream(input))
            val magic = ByteArray(4)
            dis.readFully(magic)
            require(magic.contentEquals(byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 'S'.code.toByte(), 'K'.code.toByte()))) {
                "Invalid kobold statue magic"
            }
            val version = dis.readUnsignedShort()
            require(version == 1) { "Unsupported kobold statue version: $version" }
            val grid = dis.readUnsignedShort()
            val nMag = grid * grid
            val nGxGy = nMag * 2
            val rawMag = ByteArray(nMag)
            val rawGxGy = ByteArray(nGxGy)
            dis.readFully(rawMag)
            dis.readFully(rawGxGy)

            fun toUnitFloat(raw: ByteArray): FloatArray {
                val out = FloatArray(raw.size)
                var normSq = 0.0
                for (i in raw.indices) {
                    val v = raw[i].toFloat()
                    out[i] = v
                    normSq += (v * v).toDouble()
                }
                val inv = (1.0 / (sqrt(normSq) + 1e-6)).toFloat()
                for (i in out.indices) out[i] *= inv
                return out
            }
            return KoboldStatueTemplate(grid, toUnitFloat(rawMag), toUnitFloat(rawGxGy))
        }

        fun fromStream(input: InputStream, koboldStatue: KoboldStatueTemplate? = null): TalentFingerprintMatcher {
            val dis = DataInputStream(BufferedInputStream(input))
            val magic = ByteArray(4)
            dis.readFully(magic)
            require(magic.contentEquals(byteArrayOf('R'.code.toByte(), 'M'.code.toByte(), 'T'.code.toByte(), 'F'.code.toByte()))) {
                "Invalid talent fingerprint magic"
            }
            val version = dis.readUnsignedShort()
            require(version == 1) { "Unsupported talent fingerprint version: $version" }
            val gridSize = dis.readUnsignedShort()
            val count = dis.readUnsignedShort()
            val vecLen = gridSize * gridSize * 3
            val raw = ByteArray(vecLen)
            val entries = ArrayList<Entry>(count)

            repeat(count) {
                val slug = dis.readUTF()
                val nameZh = dis.readUTF()
                val talentNameZh = dis.readUTF()
                val cost = dis.readByte().toInt()
                val roleCode = dis.readByte().toInt()
                val role = when (roleCode) {
                    1 -> CardRole.TANK
                    2 -> CardRole.MELEE
                    3 -> CardRole.RANGED
                    4 -> CardRole.FLYING
                    5 -> CardRole.UNBOUND
                    6 -> CardRole.SPELL
                    else -> CardRole.RANGED
                }
                dis.readFully(raw)
                val vec = FloatArray(vecLen)
                var normSq = 0.0
                for (i in 0 until vecLen) {
                    val v = raw[i].toFloat()
                    vec[i] = v
                    normSq += (v * v).toDouble()
                }
                val invNorm = (1.0 / (sqrt(normSq) + 1e-6)).toFloat()
                for (i in 0 until vecLen) {
                    vec[i] *= invNorm
                }
                entries.add(Entry(slug, nameZh, talentNameZh, cost, role, vec))
            }
            return TalentFingerprintMatcher(gridSize, entries, koboldStatue)
        }
    }
}
