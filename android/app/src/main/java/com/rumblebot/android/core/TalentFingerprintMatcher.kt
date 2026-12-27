package com.rumblebot.android.core

import android.content.res.AssetManager
import android.util.Log
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.floor
import kotlin.math.max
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
    private val entries: List<Entry>
) {
    private class Entry(
        val slug: String,
        val nameZh: String,
        val talentNameZh: String,
        val cost: Int,
        val role: CardRole,
        val vector: FloatArray
    )

    private val vecLen = gridSize * gridSize * 3
    private val queryBuf = FloatArray(vecLen)

    val entryCount: Int get() = entries.size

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

    private fun bilerp(c00: Int, c10: Int, c01: Int, c11: Int, fx: Float, fy: Float): Float {
        val top = c00 + (c10 - c00) * fx
        val bot = c01 + (c11 - c01) * fx
        return top + (bot - top) * fy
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
        private const val MIN_STD = 16.0
        private const val MIN_COSINE_SCORE = 0.72f
        private const val COST_TIE_BONUS = 0.03f

        private val DX_FACTORS = doubleArrayOf(1.62, 1.72, 1.82)
        private val DY_FACTORS = doubleArrayOf(-0.18, -0.12, -0.06)
        private val SZ_FACTORS = doubleArrayOf(0.84, 0.92, 1.00)

        fun fromAssets(assets: AssetManager, path: String = DEFAULT_ASSET): TalentFingerprintMatcher? =
            try {
                assets.open(path).use { stream -> fromStream(stream) }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load $path: ${e.message}")
                null
            }

        fun fromStream(input: InputStream): TalentFingerprintMatcher {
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
            return TalentFingerprintMatcher(gridSize, entries)
        }
    }
}
