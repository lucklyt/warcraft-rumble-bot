package com.rumblebot.android.core

import android.content.Context
import java.util.Calendar

enum class AppLanguage(val code: String) {
    ZH("zh"),
    EN("en");

    val isEnglish: Boolean get() = this == EN

    companion object {
        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: ZH
    }
}

enum class ControlMethod(val code: String, val label: String) {
    ACCESSIBILITY("accessibility", "无障碍手势"),
    SHIZUKU("shizuku", "Shizuku");

    fun label(lang: AppLanguage): String = when (this) {
        ACCESSIBILITY -> if (lang.isEnglish) "Accessibility" else label
        SHIZUKU -> label
    }

    companion object {
        fun fromCode(code: String): ControlMethod =
            entries.firstOrNull { it.code == code } ?: ACCESSIBILITY
    }
}

enum class UiMode(val code: String, val label: String) {
    OVERLAY("overlay", "悬浮窗"),
    NOTIFICATION("notification", "通知栏");

    fun label(lang: AppLanguage): String = when (this) {
        OVERLAY -> if (lang.isEnglish) "Overlay" else label
        NOTIFICATION -> if (lang.isEnglish) "Notification" else label
    }

    companion object {
        fun fromCode(code: String): UiMode =
            entries.firstOrNull { it.code == code } ?: OVERLAY
    }
}

enum class BotMode(val code: String, val label: String) {
    AUTO("", "自动（优先任务，做完转竞技）"),
    PVE("pve", "普通任务 (PVE)"),
    ARCLIGHT("arclight", "弧光任务"),
    PVP("pvp", "竞技 (PVP)"),
    HALLOWEEN("halloween", "万圣节合作"),
    WINTER("winter", "冬幕节合作"),
    ARTHAS("arthas", "阿尔萨斯合作");

    fun label(lang: AppLanguage): String = if (!lang.isEnglish) label else when (this) {
        AUTO -> "Auto (Quests, then PvP)"
        PVE -> "Quests (PvE)"
        ARCLIGHT -> "Arclight Surge"
        PVP -> "PvP"
        HALLOWEEN -> "Hallow's End Co-op"
        WINTER -> "Winter Veil Co-op"
        ARTHAS -> "Arthas Co-op"
    }

    companion object {
        fun fromCode(code: String): BotMode =
            entries.firstOrNull { it.code == code } ?: HALLOWEEN
    }
}

enum class AutomationPhase(val title: String) {
    PREPARING("准备"),
    QUEUE("匹配"),
    BATTLE("战斗"),
    SETTLEMENT("结算"),
    RECOVERY("恢复");

    fun title(lang: AppLanguage): String = if (!lang.isEnglish) title else when (this) {
        PREPARING -> "Preparing"
        QUEUE -> "Queue"
        BATTLE -> "Battle"
        SETTLEMENT -> "Settlement"
        RECOVERY -> "Recovery"
    }
}

data class EngineConfig(
    val mode: String = "pve",
    val controlMethod: String = ControlMethod.ACCESSIBILITY.code,
    val uiMode: String = UiMode.OVERLAY.code,
    val language: String = AppLanguage.ZH.code,
    val scheduled: Boolean = false,
    val startTime: String = "02:00",
    val endTime: String = "22:00",
    val maxBattles: Int = 0, // 0 = unlimited
    val maxWins: Int = 0     // 0 = unlimited
) {
    val botMode: BotMode get() = BotMode.fromCode(mode)
    val controllerType: ControlMethod get() = ControlMethod.fromCode(controlMethod)
    val uiControlMode: UiMode get() = UiMode.fromCode(uiMode)
    val appLanguage: AppLanguage get() = AppLanguage.fromCode(language)

    fun permitsRun(calendar: Calendar = Calendar.getInstance()): Boolean {
        if (!scheduled) return true
        val s = parseMinutes(startTime) ?: return false
        val e = parseMinutes(endTime) ?: return false
        if (s == e) return true
        val now = calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
        return if (s < e) now in s until e else now >= s || now < e
    }

    companion object {
        fun parseMinutes(text: String): Int? {
            val parts = text.trim().split(":")
            if (parts.size != 2) return null
            val h = parts[0].toIntOrNull() ?: return null
            val m = parts[1].toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            return h * 60 + m
        }
    }
}

data class RunStatistics(
    var total: Int = 0,
    var wins: Int = 0,
    var losses: Int = 0,
    var draws: Int = 0,
    var unknown: Int = 0,
    var pvpWins: Int = 0,
    var pvpLosses: Int = 0,
    var pveWins: Int = 0,
    var pveLosses: Int = 0,
    var deployments: Int = 0,
    var experience: Int = 0,
    var arcEnergy: Int = 0,
    var arcRewarded: Boolean = false,
    var elapsedSeconds: Int = 0
) {
    val rewardLabel: String get() = if (arcRewarded) "弧光" else "经验"
    val rewardValue: Int get() = if (arcRewarded) arcEnergy else experience

    val hasModeSplit: Boolean get() = pvpWins > 0 || pvpLosses > 0 || pveWins > 0 || pveLosses > 0
    val winsCompact: String get() = if (pvpWins > 0 || pveWins > 0) "$wins(P${pvpWins}E${pveWins})" else "$wins"
    val lossesCompact: String get() = if (pvpLosses > 0 || pveLosses > 0) "$losses(P${pvpLosses}E${pveLosses})" else "$losses"
    val modeBreakdownShort: String get() = "P $pvpWins/$pvpLosses · E $pveWins/$pveLosses"
    val modeBreakdownFull: String
        get() = modeBreakdownFull(AppLanguage.ZH)

    fun modeBreakdownFull(lang: AppLanguage): String {
        val eDecided = pveWins + pveLosses
        val pDecided = pvpWins + pvpLosses
        val eRate = if (eDecided > 0) "(${pveWins * 100 / eDecided}%)" else ""
        val pRate = if (pDecided > 0) "(${pvpWins * 100 / pDecided}%)" else ""
        return if (lang.isEnglish) {
            "PvE ${pveWins}W ${pveLosses}L$eRate · PvP ${pvpWins}W ${pvpLosses}L$pRate"
        } else {
            "任务 ${pveWins}胜${pveLosses}负$eRate · 竞技 ${pvpWins}胜${pvpLosses}负$pRate"
        }
    }

    val winRateText: String
        get() {
            val decided = wins + losses
            return if (decided > 0) "${(wins * 100 / decided)}%" else "--"
        }

    val elapsedText: String
        get() {
            val totalSec = elapsedSeconds.coerceAtLeast(0)
            val h = totalSec / 3600
            val m = (totalSec % 3600) / 60
            val s = totalSec % 60
            return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
        }

    fun copyImmutable(): RunStatistics = copy()
}

data class RunLimits(
    val battles: Int? = null,
    val wins: Int? = null
) {
    fun reached(stats: RunStatistics): Boolean =
        (battles != null && battles > 0 && stats.total >= battles) ||
            (wins != null && wins > 0 && stats.wins >= wins)

    companion object {
        fun fromConfig(config: EngineConfig): RunLimits = RunLimits(
            battles = config.maxBattles.takeIf { it > 0 },
            wins = config.maxWins.takeIf { it > 0 }
        )
    }
}

data class EngineSnapshot(
    val running: Boolean = false,
    val phase: AutomationPhase = AutomationPhase.PREPARING,
    val status: String = "待机",
    val energy: Int? = null,
    val nextSlot: Int = 0,
    val statistics: RunStatistics = RunStatistics(),
    val lastLog: String = ""
)

class ConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("rumble_config", Context.MODE_PRIVATE)

    fun load(): EngineConfig = EngineConfig(
        mode = prefs.getString("mode", "pve") ?: "pve",
        controlMethod = prefs.getString("controlMethod", ControlMethod.ACCESSIBILITY.code)
            ?: ControlMethod.ACCESSIBILITY.code,
        uiMode = prefs.getString("uiMode", UiMode.OVERLAY.code) ?: UiMode.OVERLAY.code,
        language = prefs.getString("language", AppLanguage.ZH.code) ?: AppLanguage.ZH.code,
        scheduled = prefs.getBoolean("scheduled", false),
        startTime = prefs.getString("startTime", "02:00") ?: "02:00",
        endTime = prefs.getString("endTime", "22:00") ?: "22:00",
        maxBattles = prefs.getInt("maxBattles", 0),
        maxWins = prefs.getInt("maxWins", 0)
    )

    fun save(config: EngineConfig) {
        prefs.edit()
            .putString("mode", config.mode)
            .putString("controlMethod", config.controlMethod)
            .putString("uiMode", config.uiMode)
            .putString("language", config.language)
            .putBoolean("scheduled", config.scheduled)
            .putString("startTime", config.startTime)
            .putString("endTime", config.endTime)
            .putInt("maxBattles", config.maxBattles)
            .putInt("maxWins", config.maxWins)
            .apply()
    }

    fun loadStatistics(): RunStatistics = RunStatistics(
        total = prefs.getInt("stat_total", 0),
        wins = prefs.getInt("stat_wins", 0),
        losses = prefs.getInt("stat_losses", 0),
        draws = prefs.getInt("stat_draws", 0),
        unknown = prefs.getInt("stat_unknown", 0),
        pvpWins = prefs.getInt("stat_pvpWins", 0),
        pvpLosses = prefs.getInt("stat_pvpLosses", 0),
        pveWins = prefs.getInt("stat_pveWins", 0),
        pveLosses = prefs.getInt("stat_pveLosses", 0),
        deployments = prefs.getInt("stat_deployments", 0),
        experience = prefs.getInt("stat_experience", 0),
        arcEnergy = prefs.getInt("stat_arcEnergy", 0),
        arcRewarded = prefs.getBoolean("stat_arcRewarded", false),
        elapsedSeconds = prefs.getInt("stat_elapsedSeconds", 0)
    )

    fun resetStatistics() {
        saveStatistics(RunStatistics())
    }

    fun saveStatistics(stats: RunStatistics) {
        prefs.edit()
            .putInt("stat_total", stats.total)
            .putInt("stat_wins", stats.wins)
            .putInt("stat_losses", stats.losses)
            .putInt("stat_draws", stats.draws)
            .putInt("stat_unknown", stats.unknown)
            .putInt("stat_pvpWins", stats.pvpWins)
            .putInt("stat_pvpLosses", stats.pvpLosses)
            .putInt("stat_pveWins", stats.pveWins)
            .putInt("stat_pveLosses", stats.pveLosses)
            .putInt("stat_deployments", stats.deployments)
            .putInt("stat_experience", stats.experience)
            .putInt("stat_arcEnergy", stats.arcEnergy)
            .putBoolean("stat_arcRewarded", stats.arcRewarded)
            .putInt("stat_elapsedSeconds", stats.elapsedSeconds)
            .apply()
    }
}
