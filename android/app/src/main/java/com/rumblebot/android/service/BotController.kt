package com.rumblebot.android.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.rumblebot.android.core.AppLanguage
import com.rumblebot.android.core.AutomationEngine
import com.rumblebot.android.core.CardRole
import com.rumblebot.android.core.CombatHUD
import com.rumblebot.android.core.ConfigStore
import com.rumblebot.android.core.ControlMethod
import com.rumblebot.android.core.DeployOutcome
import com.rumblebot.android.core.DeploymentOverlay
import com.rumblebot.android.core.EnemyTargetPlanner
import com.rumblebot.android.core.EnergyRecognizer
import com.rumblebot.android.core.EngineConfig
import com.rumblebot.android.core.EngineSnapshot
import com.rumblebot.android.core.Frame
import com.rumblebot.android.core.FullGameDevice
import com.rumblebot.android.core.PointD
import com.rumblebot.android.core.RectD
import com.rumblebot.android.core.RunStatistics
import com.rumblebot.android.core.TacticalPlanner
import com.rumblebot.android.core.TalentFingerprintMatcher
import com.rumblebot.android.core.TemplateLibrary
import com.rumblebot.android.core.TextRecognizer
import com.rumblebot.android.shizuku.ShizukuController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

/**
 * Coordinates ScreenCaptureService frames, RumbleAccessibilityService gestures,
 * ConfigStore, and the full AutomationEngine state machine.
 */
class BotController(
    private val captureService: ScreenCaptureService,
    private val onSnapshot: (EngineSnapshot) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val configStore = ConfigStore(captureService)
    private val energyRecognizer by lazy { EnergyRecognizer.fromAssets(captureService.assets) }
    private val talentMatcher by lazy { TalentFingerprintMatcher.fromAssets(captureService.assets) }
    private val textRecognizer by lazy { TextRecognizer(languageProvider = { configStore.load().appLanguage }) }
    private val templates by lazy { TemplateLibrary(captureService.assets) }
    private val enemyTargetPlanner = EnemyTargetPlanner()

    private var job: Job? = null
    private var lastSavedStatsMs: Long = 0L
    private val isDebuggable = (captureService.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
    private var debugShotSeq = 0
    private var debugSeqInitialized = false
    private var lastLoggedStatus = ""
    private var lastLoggedMsg = ""

    @Volatile
    private var activeMethod: ControlMethod = ControlMethod.ACCESSIBILITY

    init {
        ShizukuController.init(captureService)
        val persisted = configStore.loadStatistics()
        if (!latestSnapshot.running && latestSnapshot.statistics.total == 0 && latestSnapshot.statistics.deployments == 0) {
            latestSnapshot = latestSnapshot.copy(statistics = persisted)
        }
    }

    val isRunning: Boolean
        get() = job?.isActive == true

    private val device = object : FullGameDevice {
        override suspend fun capture(): Frame? {
            return when {
                activeMethod == ControlMethod.SHIZUKU ->
                    ShizukuController.captureFrame() ?: captureService.getLatestFrame()
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    RumbleAccessibilityService.instance?.captureFrame() ?: captureService.getLatestFrame()
                else ->
                    captureService.getLatestFrame()
            }
        }

        override suspend fun tap(point: PointD): Boolean {
            return if (activeMethod == ControlMethod.SHIZUKU) {
                ShizukuController.tap(point)
            } else {
                val acc = RumbleAccessibilityService.instance ?: return false
                acc.tap(point)
            }
        }

        override suspend fun swipe(from: PointD, to: PointD, durationMs: Long): Boolean {
            return if (activeMethod == ControlMethod.SHIZUKU) {
                ShizukuController.swipe(from, to, durationMs)
            } else {
                val acc = RumbleAccessibilityService.instance ?: return false
                acc.swipe(from, to, durationMs)
            }
        }

        override suspend fun deployUsingOverlay(
            from: PointD,
            before: Frame,
            hud: CombatHUD,
            fallback: PointD,
            hpBarBounds: RectD?,
            cardCost: Int?,
            cameraAtTop: Boolean,
            deployParity: Int,
            cardRole: CardRole?,
            cardName: String?
        ): DeployOutcome {
            val jitterFrom = PointD(
                from.x + Random.nextDouble(-10.0, 10.0),
                from.y + Random.nextDouble(-10.0, 10.0)
            )
            val rawLiftY = before.contentBounds.minY + (hud.top - before.contentBounds.minY) * 0.56
            // Anchor top safety bounds to the dynamically located HP bar when available so
            // notches/tall aspect ratios stay clear of portraits/timer/pause bar.
            val enemyScanTop = hpBarBounds?.let { it.maxY + it.height * 1.1 }
            val overlayTop = hpBarBounds?.let { it.maxY + it.height * 3.8 }
            val minSafeY = (hpBarBounds?.let { it.maxY + it.height * 5.0 }
                ?: (before.contentBounds.minY + before.contentBounds.height * 0.18))
                .coerceIn(before.contentBounds.minY, (hud.top - hud.energyBounds.height * 0.5).coerceAtLeast(before.contentBounds.minY))
            val maxSafeY = minOf(
                hud.top - hud.energyBounds.height * 0.45,
                before.contentBounds.minY + before.contentBounds.height * 0.77
            )
            val glyph = hud.slots.sumOf { it.costBounds.height } / maxOf(1, hud.slots.size)
            val tacticalRegion = RectD(
                before.contentBounds.minX,
                minSafeY,
                before.contentBounds.width,
                (maxSafeY - minSafeY).coerceAtLeast(1.0)
            )
            val lift = PointD(
                (before.contentBounds.midX + Random.nextDouble(-18.0, 18.0))
                    .coerceIn(before.contentBounds.minX + 24.0, before.contentBounds.maxX - 24.0),
                rawLiftY.coerceIn(minSafeY, maxSafeY.coerceAtLeast(minSafeY))
            )
            Log.d(TAG, "Deploy [${activeMethod.code}] frame=${before.width}x${before.height} from=$jitterFrom lift=$lift fallback=$fallback")

            if (activeMethod == ControlMethod.SHIZUKU) {
                if (!ShizukuController.isReady) return DeployOutcome(fallback, "Shizuku 未就绪", hadOverlay = false)
                try {
                    ShizukuController.motionEvent("DOWN", jitterFrom)
                    delay(Random.nextLong(40L, 66L))
                    // 60Hz curved ease-in-out drag directly inside ShellUserService.
                    ShizukuController.smoothMove(jitterFrom, lift, durationMs = Random.nextLong(175L, 225L))
                    delay(Random.nextLong(100L, 135L))
                    val held = ShizukuController.captureFrame() ?: captureService.getLatestFrame() ?: before
                    val overlay = DeploymentOverlay.detect(before, held, hud, overlayTop)
                    val enemy = enemyTargetPlanner.target(
                        held,
                        hud,
                        enemyScanTop,
                        cameraAtTop,
                        excludeRect = OverlayController.currentScreenBounds,
                        defenseCenter = if (!cameraAtTop) overlay?.point else null
                    )
                    val directEnemy = enemy?.takeIf { it.source != "warning" }?.point
                    val isDirectDropRole = (cardRole == CardRole.SPELL || cardRole == CardRole.UNBOUND) && directEnemy != null
                    val pick = if (isDirectDropRole) null else overlay?.let {
                        val veins = if (cardRole == CardRole.MINER || (cardRole == null && cardCost == 1) || enemy == null) {
                            TacticalPlanner.detectGoldVeins(held, tacticalRegion, glyph)
                        } else emptyList()
                        val allies = TacticalPlanner.detectFriendlyUnits(held, tacticalRegion, glyph)
                        it.chooseTarget(
                            enemyTarget = enemy?.point,
                            enemyIsBaseDefense = enemy?.source == "base_defense",
                            cardCost = cardCost,
                            goldVeins = veins,
                            friendlyUnits = allies,
                            glyph = glyph,
                            deployParity = deployParity,
                            cardRole = cardRole
                        )
                    }
                    val rawTarget = if (isDirectDropRole) directEnemy!! else (pick?.point ?: directEnemy ?: fallback)
                    val target = PointD(
                        (rawTarget.x + Random.nextDouble(-8.0, 8.0))
                            .coerceIn(before.contentBounds.minX + 16.0, before.contentBounds.maxX - 16.0),
                        (rawTarget.y + Random.nextDouble(-6.0, 6.0))
                            .coerceIn(minSafeY, maxSafeY.coerceAtLeast(minSafeY))
                    )
                    ShizukuController.smoothMove(lift, target, durationMs = Random.nextLong(145L, 195L))
                    delay(Random.nextLong(18L, 34L))
                    ShizukuController.motionEvent("UP", target)
                    val strategy = if (isDirectDropRole) {
                        if (cardRole == CardRole.SPELL) "法术打击(${enemy!!.neighbors})" else "空降切敌(${enemy!!.neighbors})"
                    } else formatStrategy(pick, enemy)
                    Log.d(TAG, "Deploy[shizuku] target=$target strategy=$strategy mini=${cardName ?: "?"} zones=${pick?.zoneCount ?: 0} overlay=${overlay != null} enemy=${enemy != null}")
                    if (isDebuggable) {
                        saveDebugDeploy(held, enemy, target, strategy, pick?.zoneCount ?: 0, overlay != null, cardCost, cameraAtTop, cardRole, cardName)
                    }
                    return DeployOutcome(target, strategy, hadOverlay = overlay != null || isDirectDropRole)
                } catch (e: Exception) {
                    ShizukuController.motionEvent("CANCEL", jitterFrom)
                    throw e
                }
            }

            val acc = RumbleAccessibilityService.instance
                ?: return DeployOutcome(fallback, "无障碍未连接", hadOverlay = false)

            val stroke = acc.dragHold(jitterFrom, lift, durationMs = Random.nextLong(160L, 200L))
            if (stroke == null) {
                Log.w(TAG, "dragHold failed, fallback swipe")
                delay(80L)
                val swiped = acc.swipe(jitterFrom, fallback, durationMs = Random.nextLong(270L, 330L))
                return DeployOutcome(fallback, if (swiped) "直接拖拽" else "手势取消", hadOverlay = false)
            }

            delay(Random.nextLong(80L, 105L))
            val held = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) acc.captureFrame() else null)
                ?: captureService.getLatestFrame()
                ?: before
            val overlay = DeploymentOverlay.detect(before, held, hud, overlayTop)
            val enemy = enemyTargetPlanner.target(
                        held,
                        hud,
                        enemyScanTop,
                        cameraAtTop,
                        excludeRect = OverlayController.currentScreenBounds,
                        defenseCenter = if (!cameraAtTop) overlay?.point else null
                    )
            val directEnemy = enemy?.takeIf { it.source != "warning" }?.point
            val isDirectDropRole = (cardRole == CardRole.SPELL || cardRole == CardRole.UNBOUND) && directEnemy != null
            val pick = if (isDirectDropRole) null else overlay?.let {
                val veins = if (cardRole == CardRole.MINER || (cardRole == null && cardCost == 1) || enemy == null) {
                    TacticalPlanner.detectGoldVeins(held, tacticalRegion, glyph)
                } else emptyList()
                val allies = TacticalPlanner.detectFriendlyUnits(held, tacticalRegion, glyph)
                it.chooseTarget(
                    enemyTarget = enemy?.point,
                    enemyIsBaseDefense = enemy?.source == "base_defense",
                    cardCost = cardCost,
                    goldVeins = veins,
                    friendlyUnits = allies,
                    glyph = glyph,
                    deployParity = deployParity,
                    cardRole = cardRole
                )
            }
            val rawTarget = if (isDirectDropRole) directEnemy!! else (pick?.point ?: directEnemy ?: fallback)
            val target = PointD(
                (rawTarget.x + Random.nextDouble(-8.0, 8.0))
                    .coerceIn(before.contentBounds.minX + 16.0, before.contentBounds.maxX - 16.0),
                (rawTarget.y + Random.nextDouble(-6.0, 6.0))
                    .coerceIn(minSafeY, maxSafeY.coerceAtLeast(minSafeY))
            )

            // Use a clean single release-drag from the held card position to the chosen legal target.
            val released = acc.releaseDrag(stroke, lift, target, durationMs = Random.nextLong(130L, 170L))
            if (!released) {
                Log.w(TAG, "releaseDrag failed, fallback swipe")
                delay(80L)
                val swiped = acc.swipe(jitterFrom, target, durationMs = Random.nextLong(280L, 340L))
                return DeployOutcome(target, if (swiped) "直接拖拽" else "手势取消", hadOverlay = overlay != null || isDirectDropRole)
            }

            val strategy = if (isDirectDropRole) {
                if (cardRole == CardRole.SPELL) "法术打击(${enemy!!.neighbors})" else "空降切敌(${enemy!!.neighbors})"
            } else formatStrategy(pick, enemy)
            Log.d(TAG, "Deploy target=$target strategy=$strategy mini=${cardName ?: "?"} zones=${pick?.zoneCount ?: 0} overlay=${overlay != null} enemy=${enemy != null}")
            if (isDebuggable) {
                saveDebugDeploy(held, enemy, target, strategy, pick?.zoneCount ?: 0, overlay != null, cardCost, cameraAtTop, cardRole, cardName)
            }
            return DeployOutcome(target, strategy, hadOverlay = overlay != null || isDirectDropRole)
        }

        private fun saveDebugDeploy(
            frame: Frame,
            enemy: com.rumblebot.android.core.EnemyTarget?,
            target: PointD,
            strategy: String,
            zones: Int,
            hasOverlay: Boolean,
            cardCost: Int? = null,
            cameraAtTop: Boolean = false,
            cardRole: CardRole? = null,
            cardName: String? = null
        ) {
            scope.launch(Dispatchers.IO) {
                try {
                    val dir = File(captureService.filesDir, "debug_deploys")
                    if (!dir.exists()) dir.mkdirs()
                    if (!debugSeqInitialized) {
                        debugSeqInitialized = true
                        val maxExisting = dir.listFiles { f -> f.name.endsWith(".jpg") }
                            ?.mapNotNull { Regex("""deploy_(\d+)\.jpg""").matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() }
                            ?.filter { it < 900 || it >= 1000 }
                            ?.maxOrNull() ?: 0
                        debugShotSeq = maxExisting
                    }
                    val seq = ++debugShotSeq
                    // Evict oldest screenshots by lastModified so lexicographical wraparound never deletes fresh shots.
                    val existing = dir.listFiles { f -> f.name.endsWith(".jpg") }?.sortedBy { it.lastModified() } ?: emptyList()
                    if (existing.size >= 60) {
                        existing.take(existing.size - 59).forEach { it.delete() }
                    }
                    val bmp = Bitmap.createBitmap(frame.width, frame.height, Bitmap.Config.ARGB_8888)
                    val pixels = IntArray(frame.width * frame.height)
                    for (y in 0 until frame.height) {
                        for (x in 0 until frame.width) {
                            pixels[y * frame.width + x] = Color.rgb(
                                frame.red(x, y),
                                frame.green(x, y),
                                frame.blue(x, y)
                            )
                        }
                    }
                    bmp.setPixels(pixels, 0, frame.width, 0, 0, frame.width, frame.height)
                    val canvas = Canvas(bmp)
                    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        textSize = (frame.width * 0.028f).coerceAtLeast(28f)
                        isFakeBoldText = true
                        setShadowLayer(4f, 0f, 2f, Color.BLACK)
                    }
                    if (enemy != null) {
                        val ePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.YELLOW
                            style = Paint.Style.STROKE
                            strokeWidth = 6f
                        }
                        val ex = enemy.point.x.toFloat()
                        val ey = enemy.point.y.toFloat()
                        canvas.drawCircle(ex, ey, 38f, ePaint)
                        canvas.drawLine(ex - 55f, ey, ex + 55f, ey, ePaint)
                        canvas.drawLine(ex, ey - 55f, ex, ey + 55f, ePaint)
                        textPaint.color = Color.YELLOW
                        canvas.drawText("E:${enemy.source}(${enemy.neighbors})", ex + 44f, ey + 12f, textPaint)
                    }
                    val tPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.GREEN
                        style = Paint.Style.STROKE
                        strokeWidth = 6f
                    }
                    val tx = target.x.toFloat()
                    val ty = target.y.toFloat()
                    canvas.drawCircle(tx, ty, 32f, tPaint)
                    canvas.drawLine(tx - 48f, ty, tx + 48f, ty, tPaint)
                    canvas.drawLine(tx, ty - 48f, tx, ty + 48f, tPaint)
                    textPaint.color = Color.GREEN
                    val identityTag = cardName ?: cardRole?.label ?: ""
                    val roleTag = if (identityTag.isNotEmpty()) "·$identityTag" else ""
                    canvas.drawText("DEPLOY [费${cardCost ?: "?"}$roleTag] $strategy", 24f, 96f, textPaint)

                    val file = File(dir, "deploy_${"%05d".format(seq)}.jpg")
                    FileOutputStream(file).use { out ->
                        bmp.compress(Bitmap.CompressFormat.JPEG, 78, out)
                    }
                    bmp.recycle()
                    val logLine = "#${"%05d".format(seq)} cost=${cardCost ?: "?"} role=${cardRole?.label ?: "?"} mini=${cardName ?: "?"} camTop=$cameraAtTop strategy=$strategy zones=$zones overlay=$hasOverlay " +
                        "enemy=${enemy?.let { "${it.source}(${it.neighbors})@(${it.point.x.toInt()},${it.point.y.toInt()})" } ?: "none"} " +
                        "target=(${target.x.toInt()},${target.y.toInt()})\n"
                    File(dir, "log.txt").appendText(logLine)
                } catch (e: Exception) {
                    Log.w(TAG, "saveDebugDeploy failed: ${e.message}")
                }
            }
        }

        private fun formatStrategy(
            pick: DeploymentOverlay.PickResult?,
            enemy: com.rumblebot.android.core.EnemyTarget?
        ): String {
            val base = when {
                pick != null && pick.choseDefenseZone && enemy != null -> "回防蓝区(${pick.zoneCount}区)贴敌(${enemy.neighbors})"
                pick != null && pick.choseUpperZone && enemy != null -> "上方蓝区(${pick.zoneCount}区)贴敌(${enemy.neighbors})"
                pick != null && pick.choseUpperZone -> "上方蓝区(${pick.zoneCount}区)"
                pick != null && enemy != null -> "蓝区贴敌(${enemy.neighbors})"
                pick != null -> "蓝区内部"
                enemy != null -> "敌方目标(${enemy.neighbors})"
                else -> "战场兜底"
            }
            val note = pick?.tacticalNote.orEmpty()
            return if (note.isNotEmpty()) "$base·$note" else base
        }

        override suspend fun back(): Boolean {
            return if (activeMethod == ControlMethod.SHIZUKU) {
                ShizukuController.back()
            } else {
                val acc = RumbleAccessibilityService.instance ?: return false
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }

        override suspend fun openGame(): Boolean {
            return try {
                val intent = captureService.packageManager.getLaunchIntentForPackage(GAME_PACKAGE)
                    ?: return false
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                captureService.startActivity(intent)
                true
            } catch (_: Exception) {
                false
            }
        }

        override suspend fun restartGame(): Boolean {
            if (activeMethod == ControlMethod.SHIZUKU) {
                if (!ShizukuController.forceStop(GAME_PACKAGE)) {
                    ShizukuController.home()
                }
            } else {
                val acc = RumbleAccessibilityService.instance
                acc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            }
            delay(1500L)
            return openGame()
        }
    }

    fun start(overrideConfig: EngineConfig? = null) {
        if (isRunning) return
        val config = overrideConfig ?: configStore.load()
        val isEn = config.appLanguage.isEnglish
        activeMethod = config.controllerType
        if (activeMethod == ControlMethod.ACCESSIBILITY && !RumbleAccessibilityService.isConnected) {
            onSnapshot(latestSnapshot.copy(running = false, status = if (isEn) "Enable Accessibility first" else "请先开启无障碍服务"))
            return
        }
        if (activeMethod == ControlMethod.SHIZUKU && ShizukuController.isRunning() && !ShizukuController.hasPermission()) {
            onSnapshot(latestSnapshot.copy(running = false, status = if (isEn) "Grant Shizuku first" else "请先授权 Shizuku"))
            return
        }
        val previousJob = job
        val initialStats = configStore.loadStatistics()
        val currentRunJob = scope.launch {
            previousJob?.cancel()
            previousJob?.join()
            if (activeMethod == ControlMethod.SHIZUKU && !ShizukuController.ensureReady()) {
                val err = latestSnapshot.copy(running = false, status = if (isEn) "Shizuku connection failed" else "Shizuku 服务连接失败")
                latestSnapshot = err
                onSnapshot(err)
                onSnapshotGlobal?.invoke(err)
                return@launch
            }
            val engine = AutomationEngine(
                config = config,
                device = device,
                textRecognizer = textRecognizer,
                energyRecognizer = energyRecognizer,
                templates = templates,
                initialStatistics = initialStats,
                talentMatcher = talentMatcher,
                overlayBoundsProvider = { OverlayController.currentScreenBounds },
                onSnapshot = { snapshot ->
                    latestSnapshot = snapshot
                    val now = System.currentTimeMillis()
                    if (!snapshot.running || now - lastSavedStatsMs >= 1000L) {
                        lastSavedStatsMs = now
                        configStore.saveStatistics(snapshot.statistics)
                    }
                    if (isDebuggable && (snapshot.status != lastLoggedStatus || snapshot.lastLog != lastLoggedMsg)) {
                        lastLoggedStatus = snapshot.status
                        lastLoggedMsg = snapshot.lastLog
                        appendEventLog(snapshot)
                    }
                    onSnapshot(snapshot)
                    onSnapshotGlobal?.invoke(snapshot)
                }
            )
            try {
                engine.run(isRunning = { isRunning })
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AutomationEngine error", e)
                val err = latestSnapshot.copy(
                    running = false,
                    status = if (isEn) "Error: ${e.message ?: "unknown"}" else "运行异常：${e.message ?: "未知"}"
                )
                configStore.saveStatistics(err.statistics)
                latestSnapshot = err
                onSnapshot(err)
                onSnapshotGlobal?.invoke(err)
            }
        }
        job = currentRunJob
    }

    private fun appendEventLog(snapshot: EngineSnapshot) {
        scope.launch(Dispatchers.IO) {
            try {
                val dir = File(captureService.filesDir, "debug_deploys")
                if (!dir.exists()) dir.mkdirs()
                val logFile = File(dir, "events.log")
                if (logFile.exists() && logFile.length() > 300_000L) {
                    val bytes = logFile.readBytes()
                    val start = (bytes.size - 200_000).coerceAtLeast(0)
                    logFile.writeBytes(bytes.copyOfRange(start, bytes.size))
                }
                val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
                val s = snapshot.statistics
                val line = "$ts | run=${snapshot.running} | ${snapshot.status} | ${snapshot.lastLog} | " +
                    "W=${s.wins} L=${s.losses} T=${s.total} D=${s.deployments} Arc=${s.arcEnergy}\n"
                logFile.appendText(line)
            } catch (_: Exception) {
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        configStore.saveStatistics(latestSnapshot.statistics)
        val isEn = configStore.load().appLanguage.isEnglish
        val stopped = latestSnapshot.copy(running = false, status = if (isEn) "Stopped" else "已停止")
        latestSnapshot = stopped
        onSnapshot(stopped)
        onSnapshotGlobal?.invoke(stopped)
    }

    fun resetStatistics() {
        val zero = RunStatistics()
        configStore.saveStatistics(zero)
        val updated = latestSnapshot.copy(statistics = zero)
        latestSnapshot = updated
        onSnapshot(updated)
        onSnapshotGlobal?.invoke(updated)
    }

    fun release() {
        stop()
        textRecognizer.close()
    }

    companion object {
        private const val TAG = "RumbleBot"
        private const val GAME_PACKAGE = "com.blizzard.arc"

        @Volatile
        var latestSnapshot: EngineSnapshot = EngineSnapshot()
            private set

        @Volatile
        var onSnapshotGlobal: ((EngineSnapshot) -> Unit)? = null

        fun resetCachedStatistics() {
            latestSnapshot = latestSnapshot.copy(statistics = RunStatistics())
        }
    }
}
