package com.rumblebot.android.core

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale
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
            val spaced = token.text.replace("\u3000", " ").replace("：", ":").trim()
            TextZone.HEADER.contains(token.rect.midY, viewport) &&
                !cleanedText.contains("场") &&
                !cleanedText.contains("胜") &&
                !cleanedText.contains("负") &&
                !cleanedText.contains("识别") &&
                !cleanedText.contains("运行") &&
                !cleanedText.contains("g·") &&
                !cleanedText.contains("stop") &&
                !cleanedText.contains("idle") &&
                !cleanedText.contains("slot") &&
                !cleanedText.contains("running") &&
                !cleanedText.contains("detect") &&
                TIMER_REGEX.containsMatchIn(spaced)
        }

    fun find(target: String, exact: Boolean = false, zone: TextZone = TextZone.ANY): TextToken? {
        val cleanedTarget = cleaned(target)
        val minConf = if (cleanedTarget.length >= 2) 0.05f else 0.25f
        return tokens
            .filter {
                it.confidence >= minConf &&
                    zone.contains(it.rect.midY, viewport) &&
                    if (exact) cleaned(it.text) == cleanedTarget
                    else cleaned(it.text).contains(cleanedTarget)
            }
            .maxByOrNull { it.confidence }
    }

    fun has(target: String, zone: TextZone = TextZone.ANY): Boolean =
        find(target, zone = zone) != null

    fun findAny(targets: List<String>, exact: Boolean = false, zone: TextZone = TextZone.ANY): TextToken? =
        targets.mapNotNull { find(it, exact = exact, zone = zone) }
            .maxByOrNull { it.confidence }

    fun hasAny(targets: List<String>, exact: Boolean = false, zone: TextZone = TextZone.ANY): Boolean =
        findAny(targets, exact = exact, zone = zone) != null

    companion object {
        // Reject HH:MM:SS elapsed runtime strings (like our own overlay's "6:20:20")
        // while still matching ML Kit tokens where the pause icon `||` merges as "3:30 0" or "3:30 11".
        private val TIMER_REGEX = Regex("(?<![0-9:：])[0-4][:：][0-5][0-9](?![:：])(?:(?=[^0-9])|(?=(?:0|11)$)|$)")

        fun cleaned(text: String): String =
            text.replace(" ", "")
                .replace("\u3000", "")
                .replace("！", "!")
                .replace("：", ":")
                .lowercase(Locale.ROOT)
                .replace("晋通难度合作", "普通难度合作")
                .replace("竟技", "竞技")
                .replace("竞枝", "竞技")
                .replace("竟枝", "竞技")
                .replace("地圍", "地图")
                .replace("地围", "地图")
                .replace("地圈", "地图")
                .replace("地國", "地图")
                .replace("任多", "任务")
                .replace("仕务", "任务")
                .replace("任努", "任务")
                .replace("江始", "开始")
    }
}

/**
 * Offline Chinese + Latin OCR powered by Google ML Kit.
 * Switches between Chinese and dedicated Latin recognizers based on [languageProvider].
 */
class TextRecognizer(
    private val languageProvider: () -> AppLanguage = { AppLanguage.ZH }
) {
    @Volatile
    private var chineseInitialized = false

    @Volatile
    private var latinInitialized = false

    private val chineseClient by lazy {
        chineseInitialized = true
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }

    private val latinClient by lazy {
        latinInitialized = true
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    suspend fun recognize(frame: Frame, region: RectD? = null): TextSnapshot {
        val rect = (region ?: frame.contentBounds).intersection(frame.bounds).integral()
        val bitmap = frame.cropBitmap(rect) ?: return TextSnapshot(emptyList(), frame.contentBounds)
        val client = if (languageProvider().isEnglish) latinClient else chineseClient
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
            if (chineseInitialized) chineseClient.close()
        } catch (_: Exception) {
        }
        try {
            if (latinInitialized) latinClient.close()
        } catch (_: Exception) {
        }
    }
}
