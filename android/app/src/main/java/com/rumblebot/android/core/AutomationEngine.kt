package com.rumblebot.android.core

import android.util.Log
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot

data class DeployOutcome(
    val point: PointD,
    val strategy: String,
    val hadOverlay: Boolean = true
)

/**
 * Full platform abstraction for screen capture, gestures, and system back/game launch.
 */
interface FullGameDevice {
    suspend fun capture(): Frame?
    suspend fun tap(point: PointD): Boolean
    suspend fun swipe(from: PointD, to: PointD, durationMs: Long = 260L): Boolean
    suspend fun deployUsingOverlay(
        from: PointD,
        before: Frame,
        hud: CombatHUD,
        fallback: PointD,
        hpBarBounds: RectD? = null,
        cardCost: Int? = null,
        cameraAtTop: Boolean = false,
        deployParity: Int = 0,
        cardRole: CardRole? = null,
        cardName: String? = null
    ): DeployOutcome
    suspend fun back(): Boolean
    suspend fun openGame(): Boolean
    suspend fun restartGame(): Boolean
}

/**
 * Full Android port of `native/Core/AutomationEngine.swift`.
 * Supports all modes (auto/pve/arclight/pvp/halloween/winter/arthas),
 * navigation reconciliation, map search, settlement & reward statistics,
 * experience tome picking, scheduling, run limits, and bounded recovery.
 */
class AutomationEngine(
    private val config: EngineConfig,
    private val device: FullGameDevice,
    private val textRecognizer: TextRecognizer,
    private val energyRecognizer: EnergyRecognizer,
    private val templates: TemplateLibrary,
    private val initialStatistics: RunStatistics = RunStatistics(),
    private val talentMatcher: TalentFingerprintMatcher? = null,
    private val overlayBoundsProvider: () -> RectD? = { null },
    private val onSnapshot: (EngineSnapshot) -> Unit
) {
    private val cardRecognizer = CardRecognizer(energyRecognizer)
    private val battleStartDetector = BattleStartDetector()
    private val enemyTargetPlanner = EnemyTargetPlanner()
    private val placementPlanner = PlacementPlanner()
    private val placementTracker = PlacementTracker()
    private val navigation = NavigationReconciler()
    private val limits = RunLimits.fromConfig(config)

    private var policy = DeploymentPolicy()
    private var statistics = initialStatistics.copyImmutable()
    private var baseElapsedSeconds = initialStatistics.elapsedSeconds
    private var phase = AutomationPhase.PREPARING
    private var statusText = "启动中…"
    private var lastLog = ""
    private var lastEnergy: Int? = null
    private var previousCards: List<CardReading> = emptyList()

    private var startedMs = 0L
    private var phaseStartedMs = 0L
    private var lastActionMs = 0L
    private var lastBattleOcrMs = 0L
    private var lastCameraPeekMs = 0L
    private var cameraAtTop = false
    private var lastBaseThreatMs = 0L
    private var baseCheckClearSinceMs = 0L
    private var lastBaseThreatCheckMs = 0L
    private var baseHpRatio = -1.0
    private var pendingBaseHpDropCount = 0
    private var playerHpBarBounds: RectD? = null

    private var unknownFrames = 0
    private var missingBattleFrames = 0
    private var captureFailures = 0
    private var verifiedEventDifficulty = false
    private var countedSettlement = false
    private var countedTaskClaim = false
    private var pendingSettlementOutcome: String? = null
    private var firstDeploymentSent = false
    private var laneArrowChecked = false
    private var lastPurpleArrowCheckMs = 0L
    private var snowLaneArrowClicked = false
    private var lastSnowArrowCheckMs = 0L
    private var forwardZoneCooldownUntilMs = 0L
    private var consecutiveNoOverlayDeploys = 0
    private var pendingBounceSlot: Int = -1
    private var pendingBounceEnergy: Int = -1
    private var pendingBounceAtMs: Long = 0L
    private var objectiveCompleted = false
    private var winterTaskTabRequested = false
    private var autoQuestsExhausted = false
    private var questStartIndex = 0
    private var currentBattleIsPvp = false
    private var battleModeTagged = false
    private var normalListCandidate: PointD? = null
    private var mapSearch = MapSearchPolicy()

    private val navigationTarget: NavigationOwner
        get() = NavigationOwner.target(config.mode, autoQuestsExhausted)

    private fun emit(level: String, message: String) {
        if (level == "W" || level == "WARN") Log.w(TAG, message)
        else Log.i(TAG, message)
        lastLog = message
        publishSnapshot(running = true)
    }

    private fun publishSnapshot(running: Boolean) {
        if (startedMs > 0L) {
            statistics.elapsedSeconds = baseElapsedSeconds + ((System.currentTimeMillis() - startedMs) / 1000L).toInt()
        }
        onSnapshot(
            EngineSnapshot(
                running = running,
                phase = phase,
                status = statusText,
                energy = lastEnergy,
                nextSlot = policy.currentSlot,
                statistics = statistics.copyImmutable(),
                lastLog = lastLog
            )
        )
    }

    private fun transition(next: AutomationPhase) {
        if (next != phase) {
            phase = next
            phaseStartedMs = System.currentTimeMillis()
            if (next == AutomationPhase.BATTLE) {
                firstDeploymentSent = false
                if (!battleModeTagged) {
                    currentBattleIsPvp = navigationTarget == NavigationOwner.Arena
                    battleModeTagged = true
                }
            } else if (next == AutomationPhase.PREPARING) {
                battleModeTagged = false
            }
            emit("I", "进入${next.title}阶段")
        }
        statusText = "运行中 · ${next.title}"
        publishSnapshot(running = true)
    }

    private suspend fun tap(token: TextToken, waitMs: Long = 800L) {
        device.tap(token.center)
        lastActionMs = System.currentTimeMillis()
        normalListCandidate = null
        delay(waitMs)
    }

    private suspend fun tapPoint(point: PointD, waitMs: Long = 800L) {
        device.tap(point)
        lastActionMs = System.currentTimeMillis()
        delay(waitMs)
    }

    private fun matchTemplate(
        names: List<String>,
        frame: Frame,
        region: RectD,
        threshold: Double = 0.82,
        objectWidth: ClosedFloatingPointRange<Double>? = null
    ): TemplateMatch? {
        for (name in names) {
            val hit = templates.match(name, frame, region, threshold, objectWidth)
            if (hit != null) return hit
        }
        return null
    }

    suspend fun run(isRunning: () -> Boolean) {
        startedMs = System.currentTimeMillis()
        phaseStartedMs = startedMs
        lastActionMs = startedMs
        objectiveCompleted = false
        statistics = initialStatistics.copyImmutable()
        baseElapsedSeconds = initialStatistics.elapsedSeconds
        navigation.reset()
        policy.reset()
        mapSearch = MapSearchPolicy()

        statusText = "正在识别画面…"
        emit("I", "模式：${config.botMode.label}（本机 ML Kit OCR + 模板匹配）")

        while (isRunning()) {
            val nowMs = System.currentTimeMillis()
            statistics.elapsedSeconds = baseElapsedSeconds + ((nowMs - startedMs) / 1000L).toInt()
            publishSnapshot(running = true)

            if (!config.permitsRun() &&
                (phase == AutomationPhase.PREPARING || phase == AutomationPhase.RECOVERY)
            ) {
                statusText = "等待定时开始（${config.startTime}–${config.endTime}）"
                publishSnapshot(running = true)
                delay(1000L)
                continue
            }

            val frame = device.capture()
            if (frame == null) {
                captureFailures++
                if (captureFailures >= 3) {
                    statusText = "等待截图画面（#$captureFailures）…"
                    publishSnapshot(running = true)
                }
                delay(400L)
                continue
            }
            captureFailures = 0

            // Phase timeouts
            if ((phase == AutomationPhase.BATTLE && nowMs - phaseStartedMs > 390_000L) ||
                (phase == AutomationPhase.QUEUE && nowMs - phaseStartedMs > 120_000L)
            ) {
                emit("W", "${phase.title}阶段超时，尝试返回/重启恢复")
                device.restartGame()
                navigation.reset()
                lastActionMs = System.currentTimeMillis()
                transition(AutomationPhase.RECOVERY)
                delay(8000L)
                continue
            }

            var handled = false

            // Fast path for the pre-battle yellow circular "开始" button:
            // pixel pre-screen (<1ms) + tiny cropped OCR instead of full-screen OCR.
            if (phase == AutomationPhase.QUEUE || phase == AutomationPhase.PREPARING) {
                val disc = battleStartDetector.findCandidateDisc(frame)
                if (disc != null) {
                    val cropRegion = disc.insetBy(-disc.width * 0.15, -disc.height * 0.15)
                        .intersection(frame.contentBounds)
                    val localText = textRecognizer.recognize(frame, region = cropRegion)
                    val startToken = localText.tokens.firstOrNull {
                        TextSnapshot.cleaned(it.text).contains("开始")
                    }
                    if (startToken != null) {
                        emit("I", "快检命中黄色开始按钮，立即开战")
                        tapPoint(startToken.center, 400L)
                        handled = true
                    }
                }
            }

            // Fast path when queuing: check for HUD before invoking OCR.
            if (!handled && phase == AutomationPhase.QUEUE) {
                val reading = energyRecognizer.read(frame)
                lastEnergy = reading.value
                if (reading.value != null && frame.combatHUD != null) {
                    val snapshot = textRecognizer.recognize(frame)
                    lastBattleOcrMs = System.currentTimeMillis()
                    handled = handle(frame, snapshot)
                }
            }

            // Fast battle loop: skip OCR for up to 2s while HUD + energy are readable.
            if (!handled && phase == AutomationPhase.BATTLE && nowMs - lastBattleOcrMs < 2000L) {
                val reading = energyRecognizer.read(frame)
                lastEnergy = reading.value
                if (reading.value != null && frame.combatHUD != null) {
                    missingBattleFrames = 0
                    battle(frame, reading)
                    handled = true
                }
            }

            if (!handled) {
                val snapshot = textRecognizer.recognize(frame)
                lastBattleOcrMs = System.currentTimeMillis()
                handled = handle(frame, snapshot)
            }

            if (objectiveCompleted) {
                publishSnapshot(running = false)
                break
            }

            if (handled) {
                unknownFrames = 0
            } else {
                unknownFrames++
                if (unknownFrames == 6) {
                    emit("W", "当前界面暂未识别，不会盲点")
                }
            }

            if ((nowMs - lastActionMs > 180_000L || nowMs - phaseStartedMs > 180_000L) &&
                phase != AutomationPhase.BATTLE && phase != AutomationPhase.QUEUE
            ) {
                transition(AutomationPhase.RECOVERY)
                emit("W", "导航超过 180 秒无进展，重启游戏恢复")
                device.restartGame()
                navigation.reset()
                lastActionMs = System.currentTimeMillis()
                phaseStartedMs = lastActionMs
                delay(8000L)
            }

            delay(if (phase == AutomationPhase.BATTLE) 220L else 550L)
        }

        statusText = if (objectiveCompleted) statusText else "已停止"
        publishSnapshot(running = false)
    }

    private suspend fun handle(frame: Frame, t: TextSnapshot): Boolean {
        // 1. Event challenge-steps popup
        if (t.has("挑战步骤") || (t.has("领取每日好物") && t.has("已获取"))) {
            val area = frame.contentBounds
            val close = matchTemplate(
                listOf("winter/challenge_steps_close.png"),
                frame,
                area,
                threshold = 0.82,
                objectWidth = (area.width * 0.07)..(area.width * 0.11)
            )?.center ?: PointD(area.midX, area.minY + area.height * 0.95)
            emit("I", "关闭活动挑战步骤弹窗")
            tapPoint(close, 1000L)
            return true
        }

        // 2. Experience tome selection ("经验书")
        experienceTomeChoice(t, frame.contentBounds, frame)?.let { tome ->
            emit("I", "领取经验书：选择候选（${tome.page}）")
            tapPoint(tome.target, 2200L)
            return true
        }

        // 3. Login / account picker
        if (NavigationPage.isAuthentication(t)) {
            navigation.reset()
            lastActionMs = System.currentTimeMillis()
            phaseStartedMs = lastActionMs
            statusText = "请在游戏内完成登录/选择账号"
            publishSnapshot(running = true)
            return true
        }

        // 4. Connection / reward-claim failure / error dialogs
        val isErrorOrClaimFail = t.has("连接错误") ||
            t.has("会话错误") ||
            t.has("发生错误") ||
            t.has("网络错误") ||
            t.has("服务器错误") ||
            t.has("领取任务奖励失败") ||
            t.has("领取失败") ||
            t.has("奖励失败") ||
            t.has("获取失败") ||
            t.has("请求失败") ||
            t.has("操作失败") ||
            (t.has("失败") && !t.has("再试一次") && !t.has("世界地图") && !t.has("继续", zone = TextZone.LOWER) && t.has("确定"))
        if (isErrorOrClaimFail) {
            if (!t.has("领取")) {
                transition(AutomationPhase.RECOVERY)
            }
            for (key in listOf("重试", "确定", "重新连接", "好的", "知道了")) {
                val btn = t.find(key, zone = TextZone.CONTENT) ?: t.find(key, zone = TextZone.LOWER)
                if (btn != null) {
                    emit("W", "点击错误/失败弹窗：$key")
                    tap(btn, 1500L)
                    return true
                }
            }
        }

        // 5. Cutscene / pause dialogs
        t.find("点击跳")?.let { tap(it); return true }
        t.find("Done", zone = TextZone.HEADER)?.let { tap(it); return true }
        if (t.has("暂停")) {
            val resume = t.find("继续", zone = TextZone.CONTENT)
                ?: t.find("返回战斗", zone = TextZone.CONTENT)
            if (resume != null) {
                tap(resume)
                return true
            }
        }

        // 6. Matchmaking queue
        if (NavigationPage.isMatching(t)) {
            navigation.reset()
            transition(AutomationPhase.QUEUE)
            if (System.currentTimeMillis() - phaseStartedMs > 100_000L) {
                emit("W", "匹配超过 100 秒，取消重选")
                device.back()
                verifiedEventDifficulty = false
                lastActionMs = System.currentTimeMillis()
                transition(AutomationPhase.PREPARING)
            }
            return true
        }

        // 7. Battle pre-start button ("开始")
        val reading = energyRecognizer.read(frame)
        lastEnergy = reading.value
        val hasHUD = frame.combatHUD != null
        val timer = t.hasTimer

        battleStartDetector.find(frame, t, templates)?.let { begin ->
            emit("I", "确认开战按钮（${"%.2f".format(begin.score)}），点击开始")
            tapPoint(begin.center, 500L)
            return true
        }
        // Fallback when battle timer is visible and a centered Start button appears without HUD.
        if (!hasHUD && timer) {
            val startBtn = t.tokens.firstOrNull {
                it.confidence >= 0.25f &&
                    TextSnapshot.cleaned(it.text).trim('!') == "开始" &&
                    TextZone.LOWER.contains(it.rect.midY, t.viewport) &&
                    abs(it.center.x - frame.contentBounds.midX) < frame.contentBounds.width * 0.22
            }
            if (startBtn != null) {
                emit("I", "点击战场中央开战按钮")
                tap(startBtn, 800L)
                return true
            }
        }

        // 8. Active battle
        // Require a real combat HUD, or a timer with no clear lobby/reward footer visible,
        // so returning to the main screen or reward card never stays trapped in battle mode.
        val hasClearNonBattleFooter = t.find("领取", zone = TextZone.FOOTER) != null ||
            t.find("领取奖励", zone = TextZone.LOWER) != null ||
            (t.has("任务", zone = TextZone.FOOTER) && t.has("竞技", zone = TextZone.FOOTER)) ||
            t.has("地图", zone = TextZone.FOOTER)
        if (reading.value != null && (hasHUD || (timer && !hasClearNonBattleFooter)) &&
            !(hasClearNonBattleFooter && !timer)
        ) {
            if (phase != AutomationPhase.BATTLE) beginBattle()
            missingBattleFrames = 0
            battle(frame, reading)
            return true
        }

        // Remember settlement banner outcome across the brief fade-in before buttons appear.
        if (!countedSettlement && !eventList(t)) {
            when {
                t.find("胜利", exact = true) != null || (phase != AutomationPhase.BATTLE && t.has("胜利")) ->
                    pendingSettlementOutcome = "win"
                t.find("失败", exact = true) != null || t.find("战败", exact = true) != null ->
                    pendingSettlementOutcome = "loss"
                t.find("平局", exact = true) != null ->
                    pendingSettlementOutcome = "draw"
            }
        }

        // 9. Settlement screen
        // Never tap "再试一次" on defeat; always exit to "世界地图" so the bot rotates to a different quest.
        val continueBtn = t.find("继续", zone = TextZone.LOWER)
            ?: t.find("世界地图", zone = TextZone.LOWER)
        if (continueBtn != null && !eventList(t)) {
            navigation.reset()
            transition(AutomationPhase.SETTLEMENT)
            if (!countedSettlement) {
                statistics.total++
                val btnText = TextSnapshot.cleaned(continueBtn.text)
                fun addWin() {
                    statistics.wins++
                    if (currentBattleIsPvp) statistics.pvpWins++ else statistics.pveWins++
                }
                fun addLoss() {
                    statistics.losses++
                    if (currentBattleIsPvp) statistics.pvpLosses++ else statistics.pveLosses++
                }
                when {
                    t.has("胜利") -> addWin()
                    t.has("失败") || t.has("战败") || btnText.contains("再试一次") ||
                        t.has("再试一次", zone = TextZone.LOWER) ||
                        t.has("世界地图", zone = TextZone.LOWER) -> addLoss()
                    t.has("平局") -> statistics.draws++
                    pendingSettlementOutcome == "win" -> addWin()
                    pendingSettlementOutcome == "loss" -> addLoss()
                    pendingSettlementOutcome == "draw" -> statistics.draws++
                    btnText.contains("继续") && t.has("战斗奖励") -> addWin()
                    else -> statistics.unknown++
                }
                battleModeTagged = false
                pendingSettlementOutcome = null
                settlementReward(t, frame)?.let { record(it, statistics) }
                countedSettlement = true
                val extra = if (statistics.draws > 0 || statistics.unknown > 0) {
                    " 平${statistics.draws} 未知${statistics.unknown}"
                } else ""
                emit(
                    "I",
                    "结算：${statistics.total}场 胜${statistics.winsCompact} 负${statistics.lossesCompact}$extra 胜率${statistics.winRateText} 经验${statistics.experience} 弧光${statistics.arcEnergy}"
                )
            }
            if (limits.reached(statistics)) {
                objectiveCompleted = true
                statusText = "已达到设定上限（${statistics.total}场 / 胜${statistics.wins}场）"
                emit("I", statusText)
                return true
            }
            tap(continueBtn, 1500L)
            verifiedEventDifficulty = false
            return true
        }

        // 10. Post-quest / reward claim popups (check BEFORE the transient HUD guard so
        // returning directly to a reward card reacts immediately instead of stalling 3 OCR cycles).
        val claimBtn = t.find("领取", zone = TextZone.FOOTER)
        val claim = if (claimBtn != null) taskRewardClaim(t, frame) else null
        if (claim != null && claimBtn != null) {
            if (phase == AutomationPhase.BATTLE) {
                missingBattleFrames = 0
                transition(AutomationPhase.RECOVERY)
            }
            if (!countedTaskClaim) {
                record(claim, statistics)
                countedTaskClaim = true
                val label = if (claim.isArcEnergy) "弧光" else "经验"
                val total = if (claim.isArcEnergy) statistics.arcEnergy else statistics.experience
                emit("I", "领取任务奖励：$label +${claim.amount}（累计 $total）")
            }
            tap(claimBtn, 1300L)
            return true
        }
        // On the Map screen, ignore the upper daily-reward "领取奖励!" button (which opens the XP tome picker),
        // but still allow clicking the lower-row normal quest "领取!" button aligned with "竞技".
        val isMapScreen = NavigationPage.recognize(t, frame) == NavigationPage.Map ||
            (t.has("地图", zone = TextZone.FOOTER) && t.has("竞技", zone = TextZone.FOOTER))
        val mapOrPopupClaim = if (isMapScreen) {
            findMapQuestClaimToken(t)
        } else {
            t.find("领取奖励", zone = TextZone.LOWER) ?: claimBtn
        }
        mapOrPopupClaim?.let {
            if (phase == AutomationPhase.BATTLE) {
                missingBattleFrames = 0
                transition(AutomationPhase.RECOVERY)
            }
            emit("I", if (isMapScreen) "点击地图任务领取按钮" else "点击领取奖励")
            tap(it, 1300L)
            return true
        }

        // 11. Guard transient HUD loss during battle
        if (phase == AutomationPhase.BATTLE) {
            if (hasClearNonBattleFooter && !timer) {
                missingBattleFrames = 0
                transition(AutomationPhase.RECOVERY)
            } else {
                missingBattleFrames++
                if (hasHUD || timer) {
                    statusText = "等待槽位${policy.currentSlot + 1}（能量未知）"
                    publishSnapshot(running = true)
                    return true
                }
                if (missingBattleFrames < 2) return true
                transition(AutomationPhase.RECOVERY)
            }
        }
        if (t.has("士兵选择") || t.has("主将选择")) {
            val target = collectionChoiceTarget(t, frame.contentBounds, frame)
            emit("I", "主将/士兵选择：自动选择候选")
            tapPoint(target, 2000L)
            return true
        }
        if (t.has("等级提升")) {
            val btn = t.find("继续", zone = TextZone.LOWER) ?: t.find("确定", zone = TextZone.LOWER)
            if (btn != null) {
                emit("I", "等级提升：点击按钮继续")
                tap(btn, 1500L)
            } else {
                val area = frame.contentBounds
                emit("I", "等级提升：点击屏幕跳过")
                tapPoint(PointD(area.midX, area.minY + area.height * 0.50), 1500L)
            }
            return true
        }
        if (t.has("选择经验") || t.has("经验选择")) {
            t.find("选择", exact = true)?.let { tap(it); return true }
        }
        if (t.has("未领取的物品")) {
            matchTemplate(listOf("img/take_lost_button.png"), frame, frame.contentBounds, 0.85)?.let {
                tapPoint(it.center)
                return true
            }
        }
        if (t.has("退出游戏")) {
            t.find("取消")?.let { tap(it); return true }
        }
        if (t.has("重来") && t.has("投降")) {
            device.back()
            return true
        }
        if (phase == AutomationPhase.QUEUE) {
            statusText = "等待战斗画面载入…"
            publishSnapshot(running = true)
            return true
        }

        // 12. Menu / map navigation state machine
        return navigate(frame, t)
    }

    private fun findYellowMapClaimButton(frame: Frame): PointD? =
        Companion.findYellowMapClaimButton(frame)

    private suspend fun navigate(frame: Frame, t: TextSnapshot): Boolean {
        val page = NavigationPage.recognize(t, frame)
        val preview = t.tokens.take(10).joinToString(",") { it.text }
        Log.d(TAG, "navigate page=${page.title} target=${navigationTarget.title} tokens=[$preview]")
        val fingerprint = t.tokens
            .filter { it.confidence >= 0.25f }
            .map { TextSnapshot.cleaned(it.text) }
            .sorted()
            .joinToString("|")

        return when (navigation.decide(page, navigationTarget, fingerprint)) {
            NavigationAction.PROCEED -> {
                // On the Map screen, only tap a yellow quest "领取!" pill aligned on the same row as "竞技",
                // never the upper daily-reward "领取奖励!" pill next to the 3 glowing tome books.
                if (page == NavigationPage.Map && !t.has("加载中")) {
                    val arenaY = t.find("竞技", zone = TextZone.FOOTER)?.center?.y
                    findYellowMapClaimButton(frame, arenaY)?.let { claimCenter ->
                        emit("I", "快检命中地图任务黄色领取按钮，立即领取")
                        tapPoint(claimCenter, 1200L)
                        return true
                    }
                }
                when (navigationTarget) {
                    is NavigationOwner.Seasonal -> seasonal(frame, t)
                    NavigationOwner.Arclight -> arclight(frame, t, page)
                    else -> standard(t)
                }
            }
            NavigationAction.BACK -> {
                verifiedEventDifficulty = false
                normalListCandidate = null
                mapSearch = MapSearchPolicy()
                winterTaskTabRequested = false
                transition(AutomationPhase.PREPARING)
                emit("I", "页面归位：${page.title} → 返回（目标：${navigationTarget.title}）")
                val back = t.find("返回", zone = TextZone.FOOTER) ?: t.find("关闭", zone = TextZone.ANY)
                if (back != null) tap(back, 800L)
                else {
                    device.back()
                    lastActionMs = System.currentTimeMillis()
                    delay(800L)
                }
                true
            }
            NavigationAction.WAIT -> {
                if (page != NavigationPage.Protected && page != NavigationPage.Authentication) {
                    statusText = "识别页面中 · 目标${navigationTarget.title}"
                    publishSnapshot(running = true)
                }
                true
            }
            NavigationAction.RESTART -> {
                emit("W", "页面归位连续返回 5 次仍未到达目标，重启游戏")
                device.restartGame()
                verifiedEventDifficulty = false
                normalListCandidate = null
                mapSearch = MapSearchPolicy()
                transition(AutomationPhase.RECOVERY)
                lastActionMs = System.currentTimeMillis()
                phaseStartedMs = lastActionMs
                delay(8000L)
                true
            }
        }
    }

    private fun beginBattle() {
        navigation.reset()
        transition(AutomationPhase.BATTLE)
        countedSettlement = false
        countedTaskClaim = false
        pendingSettlementOutcome = null
        previousCards = emptyList()
        policy.reset()
        missingBattleFrames = 0
        lastCameraPeekMs = System.currentTimeMillis()
        cameraAtTop = false
        lastBaseThreatMs = 0L
        baseCheckClearSinceMs = lastCameraPeekMs
        lastBaseThreatCheckMs = 0L
        baseHpRatio = -1.0
        pendingBaseHpDropCount = 0
        playerHpBarBounds = null
        laneArrowChecked = false
        lastPurpleArrowCheckMs = 0L
        snowLaneArrowClicked = false
        lastSnowArrowCheckMs = 0L
        forwardZoneCooldownUntilMs = 0L
        consecutiveNoOverlayDeploys = 0
        pendingBounceSlot = -1
        pendingBounceEnergy = -1
        pendingBounceAtMs = 0L
    }

    private suspend fun battle(frame: Frame, reading: EnergyReading) {
        val e = reading.value ?: return
        val hud = frame.combatHUD ?: return

        // On the snow bridge map, the left lane-switch arrow may only appear after scrolling up.
        // Click it once whenever it becomes visible during the battle.
        val arrowTopY = (playerHpBarBounds?.let { it.maxY + it.height * 1.5 }
            ?: (frame.contentBounds.minY + frame.contentBounds.height * 0.14))
            .coerceIn(frame.contentBounds.minY, hud.top - 1.0)
        val arrowRegionHeight = (hud.top - arrowTopY).coerceAtMost(frame.contentBounds.height * 0.56).coerceAtLeast(0.0)
        val arrowNowMs = System.currentTimeMillis()
        if (!snowLaneArrowClicked && arrowRegionHeight > 0.0 && arrowNowMs - lastSnowArrowCheckMs >= SNOW_ARROW_CHECK_INTERVAL_MS) {
            lastSnowArrowCheckMs = arrowNowMs
            val area = frame.contentBounds
            if (hasSnowUpperGround(frame, area)) {
                val searchRegion = RectD(
                    area.minX,
                    arrowTopY,
                    area.width * 0.30,
                    arrowRegionHeight
                )
                val arrow = templates.match(
                    "combat/snow_lane_arrow.png",
                    frame,
                    searchRegion,
                    threshold = 0.78,
                    objectWidth = (area.width * 0.070)..(area.width * 0.135)
                )
                if (arrow != null) {
                    snowLaneArrowClicked = true
                    emit("I", "切换雪地路线：点击左侧箭头（${"%.2f".format(arrow.score)}）")
                    tapPoint(arrow.center, 350L)
                    return
                }
            }
        }

        // On the purple-wall bridge map, tap the upper-left lane-switch arrow once whenever visible
        // (throttled every 1s with no 3.5s/6s cutoff so arena camera pans/intros never skip it).
        if (!laneArrowChecked && arrowRegionHeight > 0.0 && arrowNowMs - lastPurpleArrowCheckMs >= SNOW_ARROW_CHECK_INTERVAL_MS) {
            lastPurpleArrowCheckMs = arrowNowMs
            val area = frame.contentBounds
            if (hasPurpleUpperWall(frame, area)) {
                val searchRegion = RectD(
                    area.minX + area.width * 0.05,
                    arrowTopY,
                    area.width * 0.47,
                    arrowRegionHeight
                )
                val arrow = templates.match(
                    "combat/lane_arrow_up.png",
                    frame,
                    searchRegion,
                    threshold = 0.72,
                    objectWidth = (area.width * 0.070)..(area.width * 0.135)
                )
                if (arrow != null) {
                    laneArrowChecked = true
                    emit("I", "切换行军路线：点击上方箭头走中桥（${"%.2f".format(arrow.score)}）")
                    tapPoint(arrow.center, 450L)
                    return
                }
            }
        }
        val hand = cardRecognizer.read(frame, e)
        val nowMs = System.currentTimeMillis()
        val b = frame.contentBounds

        if (pendingBounceSlot >= 0 && nowMs - pendingBounceAtMs >= 450L) {
            if (nowMs - pendingBounceAtMs <= 2200L && e >= pendingBounceEnergy) {
                policy.rewindTo(pendingBounceSlot)
                if (statistics.deployments > 0) statistics.deployments--
                emit("I", "出牌未生效（无蓝区退回），回退槽位${pendingBounceSlot + 1}重放")
            }
            pendingBounceSlot = -1
        }

        // Dynamically lock the top-left player base HP bar once per battle (resolution-, aspect-ratio-
        // and notch-independent), then sample only its locked inner cavity (~120 px) on subsequent frames.
        var hpBar = playerHpBarBounds
        if (hpBar == null) {
            hpBar = locatePlayerBaseHpBar(frame, b)
            if (hpBar != null) {
                playerHpBarBounds = hpBar
            }
        }
        val currentHpRatio = if (hpBar != null) measurePlayerBaseHpRatio(frame, hpBar) else -1.0
        var baseHpDropped = false
        if (currentHpRatio >= 0.0) {
            if (baseHpRatio < 0.0) {
                if (currentHpRatio > 0.04) {
                    baseHpRatio = currentHpRatio
                }
            } else if (currentHpRatio <= baseHpRatio - BASE_HP_DROP_THRESHOLD) {
                pendingBaseHpDropCount++
                if (pendingBaseHpDropCount >= 2) {
                    baseHpDropped = true
                    baseHpRatio = currentHpRatio
                    pendingBaseHpDropCount = 0
                }
            } else {
                pendingBaseHpDropCount = 0
                if (currentHpRatio > baseHpRatio + 0.03) {
                    baseHpRatio = currentHpRatio
                }
            }
        }
        if (baseHpDropped) {
            lastBaseThreatMs = nowMs
            baseCheckClearSinceMs = 0L
        }

        // At top/frontline view: snap back immediately on base HP drop, otherwise dip down
        // periodically to verify no enemy is sneaking toward the base.
        if (cameraAtTop) {
            val needReturn = baseHpDropped || (nowMs - lastCameraPeekMs >= TOP_STAY_MS)
            if (needReturn) {
                val fromPt = PointD(b.midX, b.minY + b.height * 0.72)
                val toPt = PointD(b.midX, b.minY + b.height * 0.22)
                if (device.swipe(fromPt, toPt, 340L)) {
                    cameraAtTop = false
                    lastCameraPeekMs = nowMs
                    lastSnowArrowCheckMs = 0L
                    baseCheckClearSinceMs = if (baseHpDropped) 0L else nowMs
                    emit(
                        "I",
                        if (baseHpDropped) "检测到基地掉血，立即切回基地防御" else "定时返回基地检测敌情"
                    )
                } else {
                    lastCameraPeekMs = nowMs
                }
                return
            }
        } else {
            // At base view: detect threats continuously (throttled) so we never switch away while defending.
            var threatNow = baseHpDropped
            if (!threatNow && nowMs - lastBaseThreatCheckMs >= BASE_THREAT_CHECK_INTERVAL_MS) {
                lastBaseThreatCheckMs = nowMs
                val enemy = enemyTargetPlanner.target(
                    frame,
                    hud,
                    hpBar?.let { it.maxY + it.height * 1.1 },
                    excludeRect = overlayBoundsProvider()
                )
                threatNow = isBaseThreat(enemy, b)
            }
            if (threatNow) {
                lastBaseThreatMs = nowMs
                baseCheckClearSinceMs = 0L
            } else if (baseCheckClearSinceMs == 0L) {
                baseCheckClearSinceMs = nowMs
            }
        }

        val observed = placementPlanner.targets(frame)
        val tracked = placementTracker.update(observed, frame, nowMs)
        val fallback = tracked ?: PointD(
            b.midX,
            b.minY + (hud.top - b.minY) * 0.60
        )

        val waitingCard = hand.firstOrNull { it.slot == policy.currentSlot }
        val costText = waitingCard?.cost?.toString() ?: "?"
        statusText = "槽${policy.currentSlot + 1}(${costText}) · 能量$e"
        publishSnapshot(running = true)

        val previous = previousCards
        previousCards = hand
        if (e <= 0) return

        val stable = hand.filter { card ->
            previous.any { prev ->
                prev.slot == card.slot &&
                    prev.cost == card.cost &&
                    prev.availability == CardAvailability.READY &&
                    hypot(prev.center.x - card.center.x, prev.center.y - card.center.y) < card.artwork.width * 0.15
            }
        }
        val card = policy.choose(stable)

        // Defense-first camera patrol while at base view:
        // - If a threat is visible or recently hit the base (hold window), stay on base and defend.
        // - Otherwise confirm the base stays clear for a short window, then scroll up to deploy
        //   at the frontline (both when waiting for energy and before deploying an offensive card).
        if (!cameraAtTop) {
            val threatHoldActive = lastBaseThreatMs > 0L &&
                (nowMs - lastBaseThreatMs < BASE_HOLD_AFTER_THREAT_MS)
            val baseClearConfirmed = !threatHoldActive &&
                baseCheckClearSinceMs > 0L &&
                (nowMs - baseCheckClearSinceMs >= BASE_CLEAR_BEFORE_UP_MS)
            val purpleArrowPending = !laneArrowChecked &&
                (nowMs - phaseStartedMs <= 3500L) &&
                hasPurpleUpperWall(frame, b)

            val allowForwardScroll = firstDeploymentSent &&
                (nowMs - phaseStartedMs >= FIRST_SCROLL_UP_DELAY_MS) &&
                (nowMs >= forwardZoneCooldownUntilMs)

            if (allowForwardScroll && baseClearConfirmed && !purpleArrowPending && (card == null || e < 9)) {
                val fromPt = PointD(b.midX, b.minY + b.height * 0.22)
                val toPt = PointD(b.midX, b.minY + b.height * 0.72)
                if (device.swipe(fromPt, toPt, 340L)) {
                    cameraAtTop = true
                    lastCameraPeekMs = nowMs
                    lastSnowArrowCheckMs = 0L
                    emit("I", "基地无敌情，上移镜头到前线部署")
                } else {
                    lastCameraPeekMs = nowMs
                }
                return
            }
            if (card == null) return
            // Brief base-check dwell before committing a ready card when base looks clear & gold won't cap.
            if (allowForwardScroll && !threatHoldActive && !purpleArrowPending && e < 9 &&
                baseCheckClearSinceMs > 0L &&
                (nowMs - baseCheckClearSinceMs < BASE_CLEAR_BEFORE_UP_MS)
            ) {
                return
            }
        } else if (card == null) {
            return
        }

        val slotGeometry = hud.slots.getOrNull(card.slot)
        val identified = if (slotGeometry != null) {
            talentMatcher?.match(frame, slotGeometry.costBounds, card.cost)
                ?: if (card.cost == 1) talentMatcher?.matchKoboldStatue(frame, slotGeometry.costBounds) else null
        } else null
        // Do not blindly assume untalented 1-cost cards are Kobold Miners when the statue matcher is loaded;
        // other 1-cost minis (e.g. Defias Bandits, Angry Chickens) can also lack talents.
        val resolvedRole = identified?.role ?: when {
            card.cost == 1 && talentMatcher?.hasKoboldStatue == true -> CardRole.MELEE
            else -> card.role
        }
        val resolvedName = identified?.let { "${it.nameZh}(${"%.2f".format(it.score)})" }

        val outcome = device.deployUsingOverlay(
            from = card.center,
            before = frame,
            hud = hud,
            fallback = fallback,
            hpBarBounds = hpBar,
            cardCost = card.cost,
            cameraAtTop = cameraAtTop,
            deployParity = statistics.deployments,
            cardRole = resolvedRole,
            cardName = resolvedName
        )
        val strategy = outcome.strategy
        policy.didSendDrag(card.slot)
        statistics.deployments++
        lastActionMs = System.currentTimeMillis()
        if (!firstDeploymentSent) {
            firstDeploymentSent = true
            val elapsed = (lastActionMs - phaseStartedMs) / 1000.0
            emit("I", "首次出牌：进战后 ${"%.1f".format(elapsed)}s（槽位${card.slot + 1}）")
        }
        previousCards = hand.filter { it.slot != card.slot }
        statusText = "已出牌 #${statistics.deployments}（$strategy）"
        publishSnapshot(running = true)

        consecutiveNoOverlayDeploys = if (outcome.hadOverlay) 0 else (consecutiveNoOverlayDeploys + 1)
        if (!outcome.hadOverlay) {
            pendingBounceSlot = card.slot
            pendingBounceEnergy = e
            pendingBounceAtMs = lastActionMs
        }

        if ((cameraAtTop && !outcome.hadOverlay) || (!cameraAtTop && consecutiveNoOverlayDeploys >= 2)) {
            // Wait for any illegal-drop bounce animation to finish before swiping back to base.
            delay(400L)
            val fromPt = PointD(b.midX, b.minY + b.height * 0.76)
            val toPt = PointD(b.midX, b.minY + b.height * 0.18)
            if (device.swipe(fromPt, toPt, 360L)) {
                cameraAtTop = false
                val swipeDoneMs = System.currentTimeMillis()
                lastCameraPeekMs = swipeDoneMs
                lastSnowArrowCheckMs = 0L
                baseCheckClearSinceMs = swipeDoneMs
                forwardZoneCooldownUntilMs = swipeDoneMs + FORWARD_NO_OVERLAY_COOLDOWN_MS
                consecutiveNoOverlayDeploys = 0
                emit("I", "前线暂无可用蓝区，切回基地部署")
            }
        }
    }

    private suspend fun seasonal(frame: Frame, t: TextSnapshot): Boolean {
        currentBattleIsPvp = false
        battleModeTagged = true
        val isHalloween = config.mode == "halloween"
        val isWinter = config.mode == "winter"
        val difficulty = "普通难度合作"

        if (eventList(t)) {
            mapSearch = MapSearchPolicy()
            transition(AutomationPhase.PREPARING)
            verifiedEventDifficulty = false
            if (isWinter && !winterTaskTabRequested) {
                winterTaskTabRequested = true
                t.find("任务", exact = true, zone = TextZone.TABS)?.let {
                    emit("I", "切换到冬幕节任务标签")
                    tap(it)
                    return true
                }
            }
            if (t.has("活动挑战") || t.has("制作南瓜灯") || t.has("使用万圣节棋子")) {
                t.find("任务", exact = true, zone = TextZone.TABS)?.let {
                    tap(it)
                    return true
                }
            }
            t.find(difficulty, zone = TextZone.LOWER)?.let { normal ->
                val candidate = normal.center
                val prev = normalListCandidate
                if (prev != null && abs(prev.y - candidate.y) < normal.rect.height * 0.3) {
                    emit("I", "选择$difficulty")
                    tapPoint(candidate, 1200L)
                    normalListCandidate = null
                    verifiedEventDifficulty = true
                } else {
                    normalListCandidate = candidate
                }
                return true
            }
            normalListCandidate = null
            val area = frame.contentBounds
            device.swipe(
                PointD(area.midX, area.minY + area.height * 0.76),
                PointD(area.midX, area.midY),
                450L
            )
            lastActionMs = System.currentTimeMillis()
            delay(1000L)
            return true
        }

        if (t.has("开始", zone = TextZone.FOOTER) && t.has("返回", zone = TextZone.FOOTER)) {
            if (seasonalDetailMatches(t, difficulty, verifiedEventDifficulty)) {
                t.find("开始", zone = TextZone.FOOTER)?.let { start ->
                    verifiedEventDifficulty = true
                    emit("I", "详情页已确认$difficulty，开始任务")
                    tap(start, 1300L)
                    return true
                }
            }
            t.find("返回", zone = TextZone.FOOTER)?.let { back ->
                emit("W", "详情页难度不符，返回重选")
                verifiedEventDifficulty = false
                tap(back)
                return true
            }
        }

        t.find("队列", zone = TextZone.LOWER)?.let { queue ->
            if (!verifiedEventDifficulty) {
                device.back()
                lastActionMs = System.currentTimeMillis()
                return true
            }
            tap(queue, 2000L)
            transition(AutomationPhase.QUEUE)
            return true
        }

        if (isHalloween) {
            matchTemplate(
                listOf("halloween/halloween_entry_native.png", "halloween/halloween_entry.png", "halloween/halloween_entry_orig.png"),
                frame,
                frame.contentBounds,
                threshold = 0.77
            )?.let { entry ->
                emit("I", "打开万圣节入口")
                tapPoint(entry.center, 1500L)
                navigation.didOpen(navigationTarget)
                return true
            }
            matchTemplate(
                listOf("halloween/halloween_tag.png", "halloween/halloween_tag_orig.png"),
                frame,
                frame.contentBounds,
                threshold = 0.80
            )?.let { beacon ->
                tapPoint(beacon.center, 2000L)
                return true
            }
            if (t.has("竞技", zone = TextZone.FOOTER)) {
                val dir = mapSearch.nextDirection()
                if (dir == null) {
                    statusText = "双向搜索未找到万圣节入口，请手动拖动至可见区域"
                    emit("W", statusText)
                    objectiveCompleted = true
                    return true
                }
                emit("I", "搜索万圣节入口：向${if (dir < 0) "左" else "右"}拖动地图")
                val area = frame.contentBounds
                val dx = area.width * 0.23 * dir
                device.swipe(PointD(area.midX - dx, area.midY), PointD(area.midX + dx, area.midY), 450L)
                lastActionMs = System.currentTimeMillis()
                delay(1200L)
                return true
            }
        } else if (isWinter) {
            val isMapFooter = t.has("竞技", zone = TextZone.FOOTER) ||
                t.has("地图", zone = TextZone.FOOTER) ||
                t.has("新奖励", zone = TextZone.FOOTER)
            if (isMapFooter) {
                t.find("冬幕节", zone = TextZone.CONTENT)?.let { label ->
                    emit("I", "打开冬幕节入口（文字）")
                    tapPoint(label.center, 1500L)
                    navigation.didOpen(navigationTarget)
                    winterTaskTabRequested = false
                    return true
                }
                val area = frame.contentBounds
                val mapRegion = RectD(area.minX, area.minY + area.height * 0.06, area.width, area.height * 0.64)
                val deerMatch = templates.match(
                    "winter/winter_deer_head.png",
                    frame,
                    mapRegion,
                    threshold = 0.54,
                    objectWidth = (area.width * 0.08)..(area.width * 0.16)
                )
                val winterEntry = deerMatch ?: templates.match(
                    "winter/winter_entry_native.png",
                    frame,
                    mapRegion,
                    threshold = 0.50,
                    objectWidth = (area.width * 0.16)..(area.width * 0.34)
                )
                winterEntry?.let { entry ->
                    val label = if (deerMatch != null) "驯鹿头" else "水晶球"
                    emit("I", "打开冬幕节入口（$label ${"%.2f".format(entry.score)}）")
                    val offsetY = if (entry.rect.height > 0.0) {
                        entry.rect.height * (if (deerMatch != null) 0.50 else 0.20)
                    } else {
                        if (deerMatch != null) area.height * 0.045 else area.height * 0.03
                    }
                    val target = PointD(entry.center.x, entry.center.y + offsetY)
                    tapPoint(target, 1500L)
                    navigation.didOpen(navigationTarget)
                    mapSearch.reset()
                    winterTaskTabRequested = false
                    return true
                }
                val dir = mapSearch.nextDirection()
                if (dir == null) {
                    statusText = "双向搜索未找到冬幕节入口，请手动拖动至可见区域"
                    emit("W", statusText)
                    objectiveCompleted = true
                    return true
                }
                emit("I", "搜索冬幕节入口：向${if (dir < 0) "左" else "右"}拖动地图")
                val dx = area.width * 0.19 * dir
                device.swipe(PointD(area.midX - dx, area.midY), PointD(area.midX + dx, area.midY), 450L)
                lastActionMs = System.currentTimeMillis()
                delay(1200L)
                return true
            }
        } else if (t.has("挑战") && t.has("任务")) {
            t.find("任务", exact = true, zone = TextZone.TABS)?.let { tap(it); return true }
        }

        if (t.has("点击")) {
            t.find("开始", zone = TextZone.LOWER)?.let { tap(it); return true }
        }
        return false
    }

    private suspend fun arclight(frame: Frame, t: TextSnapshot, page: NavigationPage): Boolean {
        currentBattleIsPvp = false
        battleModeTagged = true
        transition(AutomationPhase.PREPARING)
        if (page == NavigationPage.Arclight || page == NavigationPage.UnownedDetail) {
            if (ArclightPage.isComplete(t)) {
                objectiveCompleted = true
                statusText = "当前区域弧光任务已全部完成（5/5）"
                emit("I", statusText)
                return true
            }
            t.find("开始", zone = TextZone.LOWER)?.let { tap(it, 1500L); return true }
            t.find("领取奖励", zone = TextZone.CONTENT)?.let { tap(it); return true }
            val row = t.tokens
                .filter {
                    it.confidence >= 0.25f &&
                        TextZone.CONTENT.contains(it.rect.midY, t.viewport) &&
                        TextSnapshot.cleaned(it.text).contains("奖励")
                }
                .minByOrNull { it.rect.midY }
            if (row != null) {
                tap(row)
                navigation.didOpen(NavigationOwner.Arclight)
                return true
            }
            matchTemplate(
                listOf("arclight/task_list_tag.png", "arclight/task_list_tag2.png"),
                frame,
                frame.contentBounds,
                threshold = 0.85
            )?.let { hit ->
                tapPoint(hit.center)
                navigation.didOpen(NavigationOwner.Arclight)
                return true
            }
            return false
        }

        if (page != NavigationPage.Map) return false
        if (ArclightPage.hasMapMarkerColors(frame)) {
            val area = frame.contentBounds
            val mapArea = RectD(area.minX, area.minY + area.height * 0.1, area.width, area.height * 0.59)
            val intros = (1..16).map { "arclight/intro${if (it == 1) "" else it.toString()}.png" }
            for (name in listOf("arclight/map_tag.png") + intros) {
                val entry = templates.match(
                    name,
                    frame,
                    mapArea,
                    threshold = 0.86,
                    objectWidth = (area.width * 0.025)..(area.width * 0.20)
                )
                if (entry != null) {
                    emit("I", "找到弧光任务入口：$name")
                    tapPoint(entry.center)
                    navigation.didOpen(NavigationOwner.Arclight)
                    return true
                }
            }
        }
        val dir = mapSearch.nextDirection()
        if (dir == null) {
            statusText = "未找到可用弧光入口，请移动至弧光区域后重试"
            emit("W", statusText)
            objectiveCompleted = true
            return true
        }
        val area = frame.contentBounds
        val dx = area.width * 0.23 * dir
        emit("I", "搜索弧光入口：向${if (dir < 0) "左" else "右"}拖动地图")
        device.swipe(PointD(area.midX - dx, area.midY), PointD(area.midX + dx, area.midY), 450L)
        lastActionMs = System.currentTimeMillis()
        delay(1200L)
        return true
    }

    private suspend fun standard(t: TextSnapshot): Boolean {
        transition(AutomationPhase.PREPARING)
        if (NavigationPage.recognize(t) != NavigationPage.Map) {
            t.find("队列", zone = TextZone.LOWER)?.let {
                currentBattleIsPvp = navigationTarget == NavigationOwner.Arena
                battleModeTagged = true
                tap(it, 2000L)
                transition(AutomationPhase.QUEUE)
                return true
            }
            pickQuestStartButton(t, questStartIndex)?.let { (btn, chosenIdx, total) ->
                currentBattleIsPvp = false
                battleModeTagged = true
                questStartIndex++
                emit("I", "选择任务 #${chosenIdx + 1}/$total：点击开始")
                tap(btn, 1500L)
                return true
            }
        }
        val isMap = NavigationPage.recognize(t) == NavigationPage.Map
        if (config.mode == "" && isMap) {
            val tasksBtn = t.find("任务", zone = TextZone.FOOTER)
            if (tasksBtn != null && autoQuestsExhausted) {
                autoQuestsExhausted = false
                emit("I", "自动模式：检测到新任务已刷新，切回普通任务")
            } else if (tasksBtn == null && !autoQuestsExhausted && hasNoQuestsAvailable(t)) {
                autoQuestsExhausted = true
                emit("I", "自动模式：当前无可用任务，切换为竞技")
            }
        }
        if (navigationTarget == NavigationOwner.Arena) {
            t.find("乱斗", zone = TextZone.LOWER)?.let {
                currentBattleIsPvp = true
                battleModeTagged = true
                tap(it, 2000L)
                return true
            }
            t.find("竞技", zone = TextZone.FOOTER)?.let {
                currentBattleIsPvp = true
                battleModeTagged = true
                tap(it)
                navigation.didOpen(NavigationOwner.Arena)
                emit("I", "已打开竞技界面")
                return true
            }
        } else {
            if (isMap) {
                t.find("任务", zone = TextZone.FOOTER)?.let {
                    currentBattleIsPvp = false
                    battleModeTagged = true
                    tap(it)
                    navigation.didOpen(NavigationOwner.Quests)
                    emit("I", "已打开任务界面")
                    return true
                }
            }
        }
        return false
    }

    private class MapSearchPolicy {
        private var step = 0
        // +1 drags content right (moves camera left, where seasonal event islands sit).
        // Net offset: +1, +2, +1, 0, -1, -2, -1, 0, +1, +2, +3
        private val directions = intArrayOf(1, 1, -1, -1, -1, -1, 1, 1, 1, 1, 1)
        fun reset() {
            step = 0
        }
        fun nextDirection(): Int? {
            if (step >= directions.size) return null
            return directions[step++]
        }
    }

    data class SettlementReward(val amount: Int, val isArcEnergy: Boolean)
    data class ExperienceTomeChoice(val target: PointD, val page: String)

    companion object {
        private const val TAG = "RumbleBot"
        private const val TOP_STAY_MS = 6500L
        private const val BASE_CLEAR_BEFORE_UP_MS = 1800L
        private const val BASE_HOLD_AFTER_THREAT_MS = 4500L
        private const val BASE_THREAT_CHECK_INTERVAL_MS = 350L
        private const val SNOW_ARROW_CHECK_INTERVAL_MS = 1000L
        private const val FIRST_SCROLL_UP_DELAY_MS = 22_000L
        private const val FORWARD_NO_OVERLAY_COOLDOWN_MS = 28_000L
        private const val BASE_HP_DROP_THRESHOLD = 0.020
        fun pickQuestStartButton(t: TextSnapshot, index: Int): Triple<TextToken, Int, Int>? {
            val raw = t.tokens
                .filter {
                    it.confidence >= 0.25f &&
                        TextZone.LOWER.contains(it.rect.midY, t.viewport) &&
                        TextSnapshot.cleaned(it.text).contains("开始")
                }
                .sortedWith(compareBy({ it.center.x }, { it.center.y }))
            if (raw.isEmpty()) return null
            val buttons = ArrayList<TextToken>()
            for (tok in raw) {
                val dup = buttons.any { existing ->
                    hypot(existing.center.x - tok.center.x, existing.center.y - tok.center.y) <
                        maxOf(existing.rect.height, tok.rect.height) * 0.8
                }
                if (!dup) buttons.add(tok)
            }
            val safeIdx = ((index % buttons.size) + buttons.size) % buttons.size
            return Triple(buttons[safeIdx], safeIdx, buttons.size)
        }

        private val PAGE_REGEX = Regex("^([0-9]{1,2})\\s*[/／]\\s*([0-9]{1,2})$")
        private val XP_BAR_REGEX = Regex("^([0-9]{1,6})\\s*[/／]\\s*([0-9]{3,7})$")
        private val GAIN_REGEX = Regex("^[+＋][0-9][0-9,]*(?:\\D{0,2})?$")

        fun eventList(t: TextSnapshot): Boolean {
            val a = t.find("挑战", exact = true) ?: return false
            val b = t.find("任务", exact = true) ?: return false
            val c = t.find("奖励", exact = true) ?: return false
            val maxYDiff = maxOf(abs(a.center.y - b.center.y), abs(c.center.y - b.center.y))
            val maxH = maxOf(a.rect.height, b.rect.height, c.rect.height)
            return maxYDiff < maxH
        }

        fun detailDifficulty(t: TextSnapshot): String? {
            if (eventList(t)) return null
            val start = t.find("开始", zone = TextZone.FOOTER) ?: return null
            return t.tokens
                .filter {
                    it.confidence >= 0.25f &&
                        it.center.y < start.center.y &&
                        TextSnapshot.cleaned(it.text) in listOf("普通难度合作", "英雄难度合作")
                }
                .minByOrNull { it.center.y }
                ?.let { TextSnapshot.cleaned(it.text) }
        }

        fun seasonalDetailMatches(
            t: TextSnapshot,
            difficulty: String,
            selectedCooperativeRow: Boolean
        ): Boolean {
            detailDifficulty(t)?.let { return it == difficulty }
            if (!selectedCooperativeRow || eventList(t) ||
                !t.has("开始", zone = TextZone.FOOTER) ||
                !t.has("返回", zone = TextZone.FOOTER)
            ) return false
            val heroicTitle = t.tokens.any {
                val txt = TextSnapshot.cleaned(it.text)
                it.confidence >= 0.25f &&
                    it.center.y < t.viewport.midY * 1.2 &&
                    (txt.endsWith("（英雄）") || txt.endsWith("(英雄)"))
            }
            return if (heroicTitle) difficulty == "英雄难度合作" else difficulty == "普通难度合作"
        }

        fun arcEnergyIconStats(frame: Frame, tokenRect: RectD): Triple<Int, Int, Double> {
            val h = tokenRect.height.coerceAtLeast(16.0)
            fun scan(region: RectD): Triple<Int, Int, Double> {
                val r = region.intersection(frame.contentBounds)
                if (r.isEmpty) return Triple(0, 0, 0.0)
                val step = maxOf(1, (h / 18.0).toInt())
                var boltPixels = 0
                var samples = 0
                var y = r.minY.toInt()
                while (y < r.maxY.toInt()) {
                    var x = r.minX.toInt()
                    while (x < r.maxX.toInt()) {
                        val red = frame.red(x, y)
                        val green = frame.green(x, y)
                        val blue = frame.blue(x, y)
                        if (blue > 175 && blue > red * 1.55 && green > red * 1.15) {
                            boltPixels++
                        }
                        samples++
                        x += step
                    }
                    y += step
                }
                val ratio = if (samples > 0) boltPixels.toDouble() / samples.toDouble() else 0.0
                return Triple(boltPixels, samples, ratio)
            }

            // 1. Sample immediately to the right of "+N" (normal case when OCR skips the icon).
            val rightStats = scan(
                RectD(
                    tokenRect.maxX - h * 0.15,
                    tokenRect.minY - h * 0.35,
                    h * 1.95,
                    tokenRect.height + h * 0.70
                )
            )
            // 2. Also sample the trailing half inside tokenRect (when OCR swallows the bolt as e.g. "+3月").
            val tailStats = scan(
                RectD(
                    tokenRect.minX + tokenRect.width * 0.45,
                    tokenRect.minY - h * 0.20,
                    tokenRect.width * 0.65,
                    tokenRect.height + h * 0.40
                )
            )
            return if (tailStats.third > rightStats.third) tailStats else rightStats
        }

        fun hasArcEnergyIcon(frame: Frame, tokenRect: RectD): Boolean {
            val (_, samples, ratio) = arcEnergyIconStats(frame, tokenRect)
            return samples > 0 && ratio >= 0.06
        }

        fun settlementReward(t: TextSnapshot, frame: Frame? = null): SettlementReward? {
            val hasMax = t.has("最大")
            for (token in t.tokens) {
                if (!TextZone.LOWER.contains(token.rect.midY, t.viewport)) continue
                val raw = token.text.trim()
                if (!raw.startsWith("+") && !raw.startsWith("＋")) continue
                val body = raw.drop(1)
                val digits = body.takeWhile { (it in '0'..'9') || it == ',' || it == '，' }
                val number = digits.replace(",", "").replace("，", "")
                val amount = number.toIntOrNull() ?: continue
                if (amount <= 0) continue
                val suffix = body.drop(digits.length).trim()
                val isArc = if (frame != null) {
                    hasArcEnergyIcon(frame, token.rect) || hasMax
                } else {
                    suffix.isNotEmpty() || hasMax
                }
                return SettlementReward(amount, isArc)
            }
            return null
        }

        fun record(reward: SettlementReward, stats: RunStatistics) {
            if (reward.isArcEnergy) {
                stats.arcEnergy += reward.amount
                stats.arcRewarded = true
            } else {
                stats.experience += reward.amount
            }
        }

        fun taskRewardClaim(t: TextSnapshot, frame: Frame? = null): SettlementReward? {
            if (!t.has("领取", zone = TextZone.FOOTER) || !t.has("任务", zone = TextZone.CONTENT)) {
                return null
            }
            // Reuse the same icon-based classifier: cyan bolt icon -> arc energy, otherwise XP.
            return settlementReward(t, frame)
        }

        internal fun findMapQuestClaimToken(t: TextSnapshot): TextToken? {
            val arena = t.find("竞技", zone = TextZone.FOOTER) ?: return null
            return t.tokens
                .filter { tok ->
                    if (tok.confidence < 0.25f) return@filter false
                    if (!TextZone.FOOTER.contains(tok.rect.midY, t.viewport)) return@filter false
                    if (tok.center.x >= t.viewport.midX) return@filter false
                    val c = TextSnapshot.cleaned(tok.text)
                    c.contains("领取") && !c.contains("奖励") &&
                        kotlin.math.abs(tok.center.y - arena.center.y) <= maxOf(arena.rect.height, tok.rect.height) * 1.6
                }
                .maxByOrNull { it.confidence }
        }

        fun hasPurpleXpGem(frame: Frame, gainRect: RectD): Boolean {
            val h = gainRect.height.coerceAtLeast(16.0)
            val region = RectD(
                gainRect.minX + gainRect.width * 0.45,
                gainRect.minY - h * 0.35,
                gainRect.width * 0.65 + h * 1.65,
                gainRect.height + h * 0.70
            ).intersection(frame.contentBounds)
            if (region.isEmpty) return false
            val step = maxOf(1, (h / 18.0).toInt())
            var gemPixels = 0
            var samples = 0
            var y = region.minY.toInt()
            while (y < region.maxY.toInt()) {
                var x = region.minX.toInt()
                while (x < region.maxX.toInt()) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    if (r > 110 && b > 155 && b > g * 1.65 && r > g * 1.35) {
                        gemPixels++
                    }
                    samples++
                    x += step
                }
                y += step
            }
            return samples > 0 && gemPixels.toDouble() / samples.toDouble() >= 0.025
        }

        private fun isBaseThreat(enemy: EnemyTarget?, area: RectD): Boolean {
            if (enemy == null || enemy.source == "warning") return false
            return enemy.source == "base_defense" || enemy.point.y >= area.minY + area.height * 0.40
        }

        private fun isHpBarBlue(r: Int, g: Int, b: Int): Boolean =
            b > 165 && r < 115 && (b - r) > 95 && (b - g) > 45

        private fun isHpBarTrackOrDrain(r: Int, g: Int, b: Int): Boolean {
            val isNeutralDark = maxOf(r, g, b) < 115 && (r + g + b) < 260
            val isRedFlashDark = r < 135 && g < 75 && b < 85
            val isYellowDrain = r > 170 && g > 140 && b < 110
            return isNeutralDark || isRedFlashDark || isYellowDrain
        }

        private fun isHpBarFramePixel(r: Int, g: Int, b: Int): Boolean =
            maxOf(r, g, b) < 130 || (r < 155 && g < 95 && b < 95)

        /**
         * Dynamically locates the player's top-left base HP bar cavity inside the upper-left HUD
         * using color + crisp dark top/bottom borders + rightward trace across empty/drain track
         * to the metallic end cap. Independent of screen resolution, aspect ratio, and notch insets.
         */
        internal fun findYellowMapClaimButton(frame: Frame, arenaCenterY: Double? = null): PointD? {
            val b = frame.contentBounds
            val step = maxOf(3, (b.width / 180.0).toInt())
            // Anchor strictly on the right-side yellow "竞技" pill so we never click an unanchored
            // upper daily-reward "领取奖励!" pill on fade-in or partial frames.
            val rowAnchorY = arenaCenterY ?: run {
                val rightSearch = RectD(
                    b.minX + b.width * 0.50,
                    b.minY + b.height * 0.65,
                    b.width * 0.48,
                    b.height * 0.30
                )
                if (rightSearch.isEmpty) null else {
                    PixelComponents.find(frame, rightSearch, step) { r, g, bl ->
                        r > 180.0 && g > 140.0 && bl < 90.0 && r > bl * 2.2
                    }.filter { comp ->
                        val r = comp.rect
                        if (r.width < b.width * 0.16 || r.width > b.width * 0.50 || r.height <= 0.0) return@filter false
                        val aspect = r.width / r.height
                        val fill = comp.count.toDouble() / (maxOf(1.0, r.width / step.toDouble()) * maxOf(1.0, r.height / step.toDouble()))
                        aspect in 1.8..6.8 && fill >= 0.45
                    }.maxByOrNull { it.count }?.rect?.midY
                }
            } ?: return null

            // Search the broad lower-left half and locate the yellow quest "领取!" pill via connected components.
            val search = RectD(
                b.minX + b.width * 0.02,
                b.minY + b.height * 0.65,
                b.width * 0.54,
                b.height * 0.30
            )
            if (search.isEmpty) return null
            val components = PixelComponents.find(frame, search, step) { r, g, bl ->
                r > 180.0 && g > 140.0 && bl < 90.0 && r > bl * 2.2
            }
            val best = components
                .filter { comp ->
                    val r = comp.rect
                    if (r.width < b.width * 0.16 || r.width > b.width * 0.50 || r.height <= 0.0) return@filter false
                    if (kotlin.math.abs(r.midY - rowAnchorY) > maxOf(r.height * 1.1, b.height * 0.045)) {
                        return@filter false
                    }
                    val aspect = r.width / r.height
                    val cellCols = maxOf(1.0, r.width / step.toDouble())
                    val cellRows = maxOf(1.0, r.height / step.toDouble())
                    val fill = comp.count.toDouble() / (cellCols * cellRows)
                    aspect in 1.8..6.8 && fill >= 0.22
                }
                .maxByOrNull { it.count }
                ?: return null

            val r = best.rect
            var green = 0
            var samples = 0
            var y = r.minY.toInt().coerceAtLeast(0)
            val yEnd = r.maxY.toInt().coerceAtMost(frame.height)
            val xEnd = r.maxX.toInt().coerceAtMost(frame.width)
            while (y < yEnd) {
                var x = r.minX.toInt().coerceAtLeast(0)
                while (x < xEnd) {
                    val red = frame.red(x, y)
                    val grn = frame.green(x, y)
                    val blu = frame.blue(x, y)
                    samples++
                    if (grn > 160 && grn > red * 1.25 && grn > blu * 1.5) green++
                    x += step
                }
                y += step
            }
            if (samples > 0 && green.toDouble() / samples.toDouble() >= 0.08) return null
            return PointD(r.midX, r.midY)
        }

        internal fun locatePlayerBaseHpBar(frame: Frame, area: RectD): RectD? {
            val yMin = (area.minY + area.height * 0.02).toInt().coerceAtLeast(0)
            val yMax = (area.minY + area.height * 0.22).toInt().coerceAtMost(frame.height)
            val xMin = (area.minX + area.width * 0.06).toInt().coerceAtLeast(0)
            val xMax = (area.minX + area.width * 0.49).toInt().coerceAtMost(frame.width)
            if (xMax <= xMin || yMax <= yMin) return null

            val stepX = maxOf(1, (area.width / 420.0).toInt())
            val stepY = maxOf(1, (area.height / 600.0).toInt())

            data class Run(val y: Int, val start: Int, val end: Int)
            val rowRuns = ArrayList<Run>()
            var y = yMin
            while (y < yMax) {
                var bestLen = 0
                var bestStart = 0
                var bestEnd = 0
                var curStart = -1
                var x = xMin
                while (x < xMax) {
                    if (isHpBarBlue(frame.red(x, y), frame.green(x, y), frame.blue(x, y))) {
                        if (curStart < 0) curStart = x
                    } else if (curStart >= 0) {
                        val len = x - curStart
                        if (len > bestLen) {
                            bestLen = len
                            bestStart = curStart
                            bestEnd = x
                        }
                        curStart = -1
                    }
                    x += stepX
                }
                if (curStart >= 0) {
                    val len = xMax - curStart
                    if (len > bestLen) {
                        bestLen = len
                        bestStart = curStart
                        bestEnd = xMax
                    }
                }
                if (bestLen >= area.width * 0.03) {
                    rowRuns.add(Run(y, bestStart, bestEnd))
                }
                y += stepY
            }
            if (rowRuns.isEmpty()) return null

            val bands = ArrayList<MutableList<Run>>()
            var current = mutableListOf(rowRuns[0])
            for (i in 1 until rowRuns.size) {
                val prev = current.last()
                val rr = rowRuns[i]
                if (rr.y - prev.y <= stepY * 2 && abs(rr.start - prev.start) <= area.width * 0.025) {
                    current.add(rr)
                } else {
                    bands.add(current)
                    current = mutableListOf(rr)
                }
            }
            bands.add(current)

            var bestScore = -1.0
            var bestRect: RectD? = null
            for (band in bands) {
                val ty = band.first().y
                val by = band.last().y
                val bh = maxOf(stepY, by - ty + stepY)
                if (bh < area.height * 0.005 || bh > area.height * 0.032) continue

                val lx = band.map { it.start }.sorted()[band.size / 2]
                val brx = band.map { it.end }.sorted()[band.size / 2]
                val midY = (ty + by) / 2
                val pad = maxOf(2, (bh * 0.35).toInt())

                fun borderRatio(yy0Raw: Int, yy1Raw: Int): Double {
                    val yy0 = yy0Raw.coerceAtLeast(0)
                    val yy1 = yy1Raw.coerceAtMost(frame.height)
                    if (yy1 <= yy0 || brx <= lx) return 0.0
                    var dark = 0
                    var samples = 0
                    for (yy in yy0 until yy1) {
                        var xx = lx
                        while (xx < brx) {
                            if (isHpBarFramePixel(frame.red(xx, yy), frame.green(xx, yy), frame.blue(xx, yy))) {
                                dark++
                            }
                            samples++
                            xx += stepX
                        }
                    }
                    return if (samples > 0) dark.toDouble() / samples.toDouble() else 0.0
                }

                val td = borderRatio(ty - pad, ty)
                val bd = borderRatio(by + 1, by + 1 + pad)
                if (td < 0.30 || bd < 0.25) continue

                var lxFine = lx
                while (lxFine > xMin) {
                    val nx = lxFine - 1
                    if (isHpBarBlue(frame.red(nx, midY), frame.green(nx, midY), frame.blue(nx, midY))) {
                        lxFine = nx
                    } else {
                        break
                    }
                }

                var rx = brx
                val maxRx = minOf((area.minX + area.width * 0.49).toInt().coerceAtMost(frame.width), lxFine + (area.width * 0.26).toInt())
                var x = brx
                var nonTrack = 0
                val gapLimit = maxOf(3, (area.width * 0.003).toInt())
                while (x < maxRx) {
                    val r = frame.red(x, midY)
                    val g = frame.green(x, midY)
                    val bl = frame.blue(x, midY)
                    // Bright metallic end-cap starts immediately after the empty track.
                    if (minOf(r, minOf(g, bl)) >= 120) break
                    if (isHpBarBlue(r, g, bl) || isHpBarTrackOrDrain(r, g, bl)) {
                        rx = x
                        nonTrack = 0
                    } else {
                        nonTrack += 1
                        if (nonTrack >= gapLimit) break
                    }
                    x++
                }

                val totalW = rx - lxFine
                val asp = totalW.toDouble() / bh.toDouble()
                if (totalW < area.width * 0.10 || totalW > area.width * 0.28 || asp < 4.5 || asp > 20.0) {
                    continue
                }
                val score = totalW * (td + bd)
                if (score > bestScore) {
                    bestScore = score
                    bestRect = RectD(lxFine.toDouble(), ty.toDouble(), totalW.toDouble(), bh.toDouble())
                }
            }
            return bestRect
        }

        internal fun measurePlayerBaseHpRatio(frame: Frame, bar: RectD): Double {
            val lx = bar.minX.toInt().coerceAtLeast(0)
            val rx = bar.maxX.toInt().coerceAtMost(frame.width - 1)
            val ty = bar.minY.toInt().coerceAtLeast(0)
            val by = bar.maxY.toInt().coerceAtMost(frame.height - 1)
            val my = ((ty + by) / 2).coerceIn(0, frame.height - 1)
            if (rx <= lx) return -1.0

            val ys = if (by - ty < 8) {
                intArrayOf(my)
            } else {
                intArrayOf((my - 2).coerceAtLeast(0), my, (my + 2).coerceAtMost(frame.height - 1))
            }
            val stepX = maxOf(1, (rx - lx) / 120)
            var best = 0.0
            for (y in ys) {
                var blue = 0
                var total = 0
                var x = lx
                while (x <= rx) {
                    total++
                    if (isHpBarBlue(frame.red(x, y), frame.green(x, y), frame.blue(x, y))) blue++
                    x += stepX
                }
                if (total > 0) {
                    val ratio = blue.toDouble() / total.toDouble()
                    if (ratio > best) best = ratio
                }
            }
            return best
        }

        private fun hasSnowUpperGround(frame: Frame, area: RectD): Boolean {
            val x0 = area.minX.toInt().coerceAtLeast(0)
            val x1 = (area.minX + area.width * 0.35).toInt().coerceAtMost(frame.width)
            val y0 = (area.minY + area.height * 0.18).toInt().coerceAtLeast(0)
            val y1 = (area.minY + area.height * 0.48).toInt().coerceAtMost(frame.height)
            if (x1 <= x0 || y1 <= y0) return false
            val step = maxOf(2, (area.width / 100.0).toInt())
            var hits = 0
            var samples = 0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    if (b > 170 && b > r + 18 && g > r + 8) hits++
                    samples++
                    x += step
                }
                y += step
            }
            return samples > 0 && hits.toDouble() / samples.toDouble() >= 0.30
        }

        private fun hasPurpleUpperWall(frame: Frame, area: RectD): Boolean {
            val x0 = (area.minX + area.width * 0.15).toInt().coerceAtLeast(0)
            val x1 = (area.minX + area.width * 0.50).toInt().coerceAtMost(frame.width)
            val y0 = (area.minY + area.height * 0.18).toInt().coerceAtLeast(0)
            val y1 = (area.minY + area.height * 0.34).toInt().coerceAtMost(frame.height)
            if (x1 <= x0 || y1 <= y0) return false
            val step = maxOf(2, (area.width / 120.0).toInt())
            var hits = 0
            var samples = 0
            var y = y0
            while (y < y1) {
                var x = x0
                while (x < x1) {
                    val r = frame.red(x, y)
                    val g = frame.green(x, y)
                    val b = frame.blue(x, y)
                    if (r > 100 && b > 135 && b > g * 1.45 && r > g * 1.15) hits++
                    samples++
                    x += step
                }
                y += step
            }
            return samples > 0 && hits.toDouble() / samples.toDouble() >= 0.05
        }

        fun experienceTomeChoice(
            t: TextSnapshot,
            contentBounds: RectD,
            frame: Frame? = null
        ): ExperienceTomeChoice? {
            // Hard exclusions so step 2 never intercepts map, battle, detail, settlement, or claim screens.
            if (t.hasTimer ||
                eventList(t) ||
                t.has("任务", zone = TextZone.FOOTER) ||
                t.has("竞技", zone = TextZone.FOOTER) ||
                t.has("地图", zone = TextZone.FOOTER) ||
                t.has("开始", zone = TextZone.FOOTER) ||
                t.has("领取", zone = TextZone.FOOTER) ||
                t.has("继续", zone = TextZone.LOWER) ||
                t.has("再试一次", zone = TextZone.LOWER) ||
                t.has("世界地图", zone = TextZone.LOWER)
            ) {
                return null
            }

            val lower = t.tokens.filter {
                it.confidence >= 0.25f && TextZone.LOWER.contains(it.rect.midY, t.viewport)
            }
            val rowTolerance = maxOf(30.0, contentBounds.height * 0.03)
            val midX = contentBounds.midX

            // Ignore XP progress bars like "4036/200000"; only match small page indicators on the right half.
            val pageCandidates = lower.mapNotNull { token ->
                val cleaned = TextSnapshot.cleaned(token.text)
                val match = PAGE_REGEX.matchEntire(cleaned) ?: return@mapNotNull null
                val num = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                val den = match.groupValues[2].toIntOrNull() ?: return@mapNotNull null
                if (num in 1..den && den in 1..30 && token.center.x > midX) token to cleaned else null
            }.sortedByDescending { it.first.center.y }

            // Collect symmetric XP bar pairs (e.g. "4036/200000" left & "11311/90000" right).
            val xpBars = lower.filter { token ->
                val cleaned = TextSnapshot.cleaned(token.text)
                val m = XP_BAR_REGEX.matchEntire(cleaned) ?: return@filter false
                val cur = m.groupValues[1].toIntOrNull() ?: return@filter false
                val cap = m.groupValues[2].toIntOrNull() ?: return@filter false
                cap >= 100 && cur <= cap * 2
            }
            val leftBars = xpBars.filter { it.center.x < midX }
            val rightBars = xpBars.filter { it.center.x > midX }
            val symmetricBarPair = leftBars.firstNotNullOfOrNull { lb ->
                rightBars.firstOrNull { rb -> abs(lb.center.y - rb.center.y) <= rowTolerance }?.let { lb to it }
            }

            // Primary path: left-half "+N" + right-half "1 / 3" on the same row,
            // confirmed by purple XP gem pixels or a symmetric XP bar pair above when frame is available.
            for ((page, pageText) in pageCandidates) {
                val gain = lower.filter {
                    GAIN_REGEX.matches(TextSnapshot.cleaned(it.text)) &&
                        it.center.x < midX &&
                        abs(it.center.y - page.center.y) <= rowTolerance
                }.maxByOrNull { it.center.x } ?: continue

                val hasVisualConfirm = frame == null ||
                    hasPurpleXpGem(frame, gain.rect) ||
                    symmetricBarPair != null
                if (hasVisualConfirm) {
                    val target = PointD(gain.center.x, gain.center.y - contentBounds.width * 0.21)
                    return ExperienceTomeChoice(target, pageText)
                }
            }

            // Fallback path: symmetric XP bar pair + at least one corroborating signal below them
            // (page counter OR "+N" gain with purple gem).
            if (symmetricBarPair != null) {
                val (leftBar, rightBar) = symmetricBarPair
                val pairY = (leftBar.center.y + rightBar.center.y) * 0.5
                val pageBelow = pageCandidates.firstOrNull { it.first.center.y > pairY + rowTolerance * 0.5 }
                if (pageBelow != null) {
                    val target = PointD(leftBar.center.x, leftBar.center.y - contentBounds.width * 0.14)
                    return ExperienceTomeChoice(target, pageBelow.second)
                }
                val gainBelow = lower.firstOrNull {
                    GAIN_REGEX.matches(TextSnapshot.cleaned(it.text)) &&
                        it.center.x < midX &&
                        it.center.y > pairY + rowTolerance * 0.5 &&
                        (frame == null || hasPurpleXpGem(frame, it.rect))
                }
                if (gainBelow != null) {
                    val target = PointD(leftBar.center.x, leftBar.center.y - contentBounds.width * 0.14)
                    return ExperienceTomeChoice(target, "XP")
                }
            }

            return null
        }

        fun findGoldChoiceButton(frame: Frame): PointD? {
            val b = frame.contentBounds
            val y0 = (b.minY + b.height * 0.60).toInt()
            val y1 = (b.minY + b.height * 0.97).toInt()
            if (y1 <= y0 || b.width <= 0) return null
            val step = maxOf(2, (b.width / 180.0).toInt())
            val minBandHeight = maxOf(step * 2, (b.height * 0.02).toInt())
            val columns = listOf(0.04 to 0.34, 0.35 to 0.65, 0.66 to 0.96)
            for ((leftFrac, rightFrac) in columns) {
                val cx0 = (b.minX + b.width * leftFrac).toInt()
                val cx1 = (b.minX + b.width * rightFrac).toInt()
                if (cx1 <= cx0) continue
                var inBand = false
                var bandStart = 0
                var bestStart = -1
                var bestEnd = -1
                var y = y0
                while (y < y1) {
                    var hit = 0
                    var total = 0
                    var x = cx0
                    while (x < cx1) {
                        val r = frame.red(x, y)
                        val g = frame.green(x, y)
                        val bl = frame.blue(x, y)
                        if (r > 150 && g > 110 && r > bl * 2.0 && g > bl * 1.5 && r >= g) {
                            hit++
                        }
                        total++
                        x += step
                    }
                    val isGoldRow = total > 0 && hit.toDouble() / total >= 0.45
                    if (isGoldRow && !inBand) {
                        inBand = true
                        bandStart = y
                    } else if (!isGoldRow && inBand) {
                        val bandEnd = y - step
                        if (bandEnd - bandStart >= minBandHeight && bandEnd - bandStart > bestEnd - bestStart) {
                            bestStart = bandStart
                            bestEnd = bandEnd
                        }
                        inBand = false
                    }
                    y += step
                }
                if (inBand && (y1 - bandStart) >= minBandHeight && (y1 - bandStart) > bestEnd - bestStart) {
                    bestStart = bandStart
                    bestEnd = y1
                }
                if (bestStart >= 0) {
                    var minX = cx1
                    var maxX = cx0
                    var by = bestStart
                    while (by <= bestEnd) {
                        var x = cx0
                        while (x < cx1) {
                            val r = frame.red(x, by)
                            val g = frame.green(x, by)
                            val bl = frame.blue(x, by)
                            if (r > 150 && g > 110 && r > bl * 2.0 && g > bl * 1.5 && r >= g) {
                                if (x < minX) minX = x
                                if (x > maxX) maxX = x
                            }
                            x += step
                        }
                        by += step
                    }
                    if (maxX >= minX) {
                        return PointD((minX + maxX) / 2.0, (bestStart + bestEnd) / 2.0)
                    }
                }
            }
            return null
        }

        fun collectionChoiceTarget(t: TextSnapshot, contentBounds: RectD, frame: Frame? = null): PointD {
            t.find("选择", exact = true, zone = TextZone.LOWER)?.let { return it.center }
            val lower = t.tokens.filter {
                it.confidence >= 0.25f && TextZone.LOWER.contains(it.rect.midY, t.viewport)
            }
            val buttonMinY = contentBounds.minY + contentBounds.height * 0.65
            lower.filter {
                it.center.y >= buttonMinY &&
                    STAR_PLUS_N_REGEX.containsMatchIn(TextSnapshot.cleaned(it.text))
            }.minByOrNull { it.center.x }?.let { return it.center }
            if (frame != null) {
                findGoldChoiceButton(frame)?.let { return it }
            }
            lower.filter {
                PROGRESS_SEARCH_REGEX.containsMatchIn(TextSnapshot.cleaned(it.text))
            }.minByOrNull { it.center.x }?.let { progress ->
                val y = minOf(contentBounds.maxY - 1.0, progress.center.y + contentBounds.width * 0.29)
                return PointD(progress.center.x, y)
            }
            return PointD(contentBounds.midX, contentBounds.minY + contentBounds.height * 0.776)
        }

        fun hasNoQuestsAvailable(t: TextSnapshot): Boolean {
            if (t.find("任务", zone = TextZone.FOOTER) != null) return false
            if (t.find("竞技", zone = TextZone.FOOTER) == null) return false
            if (t.has("新奖励", zone = TextZone.FOOTER)) return true
            return t.tokens.any { token ->
                token.confidence >= 0.25f &&
                    TextZone.FOOTER.contains(token.rect.midY, t.viewport) &&
                    QUEST_COUNTDOWN_REGEX.containsMatchIn(TextSnapshot.cleaned(token.text))
            }
        }

        private val STAR_PLUS_N_REGEX = Regex("^[+＋][1-9][0-9]*")
        private val PROGRESS_SEARCH_REGEX = Regex("[0-9]+\\s*[/／]\\s*[0-9]+")
        private val QUEST_COUNTDOWN_REGEX = Regex("[0-9]+\\s*(小时|分钟|分|秒)")
    }
}
