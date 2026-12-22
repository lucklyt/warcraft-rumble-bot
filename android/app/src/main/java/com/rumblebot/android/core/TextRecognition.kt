package com.rumblebot.android.core

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.max

data class TextToken(
    val text: String,
    val confidence: Float,
    val rect: RectD
) {
    val center: PointD get() = PointD(rect.midX, rect.midY)
}

enum class TextZone {
    ANY, HEADER, CONTENT, LOWER, FOOTER, TABS;

    fun contains(y: Double, rect: RectD): Boolean {
        val fraction = (y - rect.minY) / max(1.0, rect.height)
        return when (this) {
            ANY -> true
            HEADER -> fraction < 0.22
            CONTENT -> fraction >= 0.1 && fraction < 0.85
            LOWER -> fraction >= 0.4
            FOOTER -> fraction >= 0.7
            TABS -> fraction >= 0.15 && fraction < 0.55
        }
    }
}

class TextSnapshot(
    val tokens: List<TextToken>,
    val viewport: RectD
) {
    val hasTimer: Boolean
        get() = tokens.any { token ->
            val cleanedText = cleaned(token.text)
            TextZone.HEADER.contains(token.rect.midY, viewport) &&
                !cleanedText.contains("场") &&
                !cleanedText.contains("胜") &&
                !cleanedText.contains("负") &&
                !cleanedText.contains("识别") &&
                !cleanedText.contains("运行") &&
                TIMER_REGEX.containsMatchIn(cleanedText)
        }

    fun find(target: String, exact: Boolean = false, zone: TextZone = TextZone.ANY): TextToken? {
        val cleanedTarget = cleaned(target)
        return tokens
            .filter {
                it.confidence >= 0.25f &&
                    zone.contains(it.rect.midY, viewport) &&
                    if (exact) cleaned(it.text) == cleanedTarget
                    else cleaned(it.text).contains(cleanedTarget)
            }
            .maxByOrNull { it.confidence }
    }

    fun has(target: String, zone: TextZone = TextZone.ANY): Boolean =
        find(target, zone = zone) != null

    companion object {
        // Reject HH:MM:SS elapsed runtime strings (like our own overlay's "6:20:20")
        private val TIMER_REGEX = Regex("(?<![0-9:：])[0-9][:：][0-5][0-9](?![0-9:：])")

        fun cleaned(text: String): String =
            text.replace(" ", "")
                .replace("\u3000", "")
                .replace("！", "!")
                .replace("晋通难度合作", "普通难度合作")
                .replace("竟技", "竞技")
                .replace("地圍", "地图")
    }
}

/**
 * Offline Chinese + Latin OCR powered by Google ML Kit.
 * Mirrors `TextRecognizer` from `native/Core/Perception.swift`.
 */
class TextRecognizer {
    private val client by lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    suspend fun recognize(frame: Frame, region: RectD? = null): TextSnapshot {
        val rect = (region ?: frame.contentBounds).intersection(frame.bounds).integral()
        val bitmap = frame.cropBitmap(rect) ?: return TextSnapshot(emptyList(), frame.contentBounds)
        return try {
            val image = InputImage.fromBitmap(bitmap, 0)
            val result = suspendCancellableCoroutine<List<TextToken>> { cont ->
                client.process(image)
                    .addOnSuccessListener { visionText ->
                        val tokens = ArrayList<TextToken>()
                        for (block in visionText.textBlocks) {
                            for (line in block.lines) {
                                val box = line.boundingBox ?: continue
                                val text = line.text.trim()
                                if (text.isEmpty()) continue
                                tokens.add(
                                    TextToken(
                                        text = text,
                                        confidence = line.confidence ?: 0.85f,
                                        rect = RectD(
                                            rect.minX + box.left.toDouble(),
                                            rect.minY + box.top.toDouble(),
                                            box.width().toDouble(),
                                            box.height().toDouble()
                                        )
                                    )
                                )
                            }
                        }
                        if (cont.isActive) cont.resume(tokens)
                    }
                    .addOnFailureListener {
                        if (cont.isActive) cont.resume(emptyList())
                    }
            }
            TextSnapshot(result, frame.contentBounds)
        } finally {
            bitmap.recycle()
        }
    }

    fun close() {
        try {
            client.close()
        } catch (_: Exception) {
        }
    }
}
