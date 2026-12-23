package com.rumblebot.android.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.util.Log
import com.rumblebot.android.core.AutomationEngine
import com.rumblebot.android.core.CombatHUD
import com.rumblebot.android.core.ConfigStore
import com.rumblebot.android.core.ControlMethod
import com.rumblebot.android.core.DeploymentOverlay
import com.rumblebot.android.core.EnemyTargetPlanner
import com.rumblebot.android.core.EnergyRecognizer
import com.rumblebot.android.core.EngineConfig
import com.rumblebot.android.core.EngineSnapshot
import com.rumblebot.android.core.Frame
import com.rumblebot.android.core.FullGameDevice
import com.rumblebot.android.core.PointD
import com.rumblebot.android.core.RunStatistics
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
    private val textRecognizer by lazy { TextRecognizer() }
    private val templates by lazy { TemplateLibrary(captureService.assets) }
    private val enemyTargetPlanner = EnemyTargetPlanner()

    private var job: Job? = null
    private var lastSavedStatsMs: Long = 0L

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
            return if (activeMethod == ControlMethod.SHIZUKU) {
                ShizukuController.captureFrame() ?: captureService.getLatestFrame()
            } else {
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
            fallback: PointD
        ): Pair<PointD, String> {
            val jitterFrom = PointD(
                from.x + Random.nextDouble(-10.0, 10.0),
                from.y + Random.nextDouble(-10.0, 10.0)
            )
            val rawLiftY = before.contentBounds.minY + (hud.top - before.contentBounds.minY) * 0.56
            // Keep target safely below top portraits/timer/pause bar (0.18) and above hand cancel line.
            val minSafeY = before.contentBounds.minY + before.contentBounds.height * 0.18
            val maxSafeY = hud.top - hud.energyBounds.height * 0.45
            val lift = PointD(
                (before.contentBounds.midX + Random.nextDouble(-18.0, 18.0))
                    .coerceIn(before.contentBounds.minX + 24.0, before.contentBounds.maxX - 24.0),
                rawLiftY.coerceIn(minSafeY, maxSafeY.coerceAtLeast(minSafeY))
            )
            Log.d(TAG, "Deploy [${activeMethod.code}] frame=${before.width}x${before.height} from=$jitterFrom lift=$lift fallback=$fallback")

            if (activeMethod == ControlMethod.SHIZUKU) {
                if (!ShizukuController.isReady) return fallback to "Shizuku 未就绪"
                try {
                    ShizukuController.motionEvent("DOWN", jitterFrom)
                    delay(Random.nextLong(40L, 66L))
                    // 60Hz curved ease-in-out drag directly inside ShellUserService.
                    ShizukuController.smoothMove(jitterFrom, lift, durationMs = Random.nextLong(175L, 225L))
                    delay(Random.nextLong(100L, 135L))
                    val held = ShizukuController.captureFrame() ?: captureService.getLatestFrame() ?: before
                    val overlay = DeploymentOverlay.detect(before, held, hud)
                    val enemy = enemyTargetPlanner.target(held, hud)
                    val pick = overlay?.chooseTarget(enemy?.point)
                    val rawTarget = pick?.point ?: enemy?.point ?: fallback
                    val target = PointD(
                        (rawTarget.x + Random.nextDouble(-8.0, 8.0))
                            .coerceIn(before.contentBounds.minX + 16.0, before.contentBounds.maxX - 16.0),
                        (rawTarget.y + Random.nextDouble(-6.0, 6.0))
                            .coerceIn(minSafeY, maxSafeY.coerceAtLeast(minSafeY))
                    )
                    ShizukuController.smoothMove(lift, target, durationMs = Random.nextLong(145L, 195L))
                    delay(Random.nextLong(18L, 34L))
                    ShizukuController.motionEvent("UP", target)
                    val strategy = formatStrategy(pick, enemy)
                    Log.d(TAG, "Deploy[shizuku] target=$target strategy=$strategy zones=${pick?.zoneCount ?: 0} overlay=${overlay != null} enemy=${enemy != null}")
                    return target to strategy
                } catch (e: Exception) {
                    ShizukuController.motionEvent("CANCEL", jitterFrom)
                    throw e
                }
            }

            val acc = RumbleAccessibilityService.instance
                ?: return fallback to "无障碍未连接"

            val stroke = acc.dragHold(jitterFrom, lift, durationMs = Random.nextLong(160L, 200L))
            if (stroke == null) {
                Log.w(TAG, "dragHold failed, fallback swipe")
                delay(80L)
                val swiped = acc.swipe(jitterFrom, fallback, durationMs = Random.nextLong(270L, 330L))
                return fallback to (if (swiped) "直接拖拽" else "手势取消")
            }

            delay(Random.nextLong(80L, 105L))
            val held = captureService.getLatestFrame() ?: before
            val overlay = DeploymentOverlay.detect(before, held, hud)
            val enemy = enemyTargetPlanner.target(held, hud)
            val pick = overlay?.chooseTarget(enemy?.point)
            val rawTarget = pick?.point ?: enemy?.point ?: fallback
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
                return target to (if (swiped) "直接拖拽" else "手势取消")
            }

            val strategy = formatStrategy(pick, enemy)
            Log.d(TAG, "Deploy target=$target strategy=$strategy zones=${pick?.zoneCount ?: 0} overlay=${overlay != null} enemy=${enemy != null}")
            return target to strategy
        }

        private fun formatStrategy(
            pick: DeploymentOverlay.PickResult?,
            enemy: com.rumblebot.android.core.EnemyTarget?
        ): String = when {
            pick != null && pick.choseUpperZone && enemy != null -> "上方蓝区(${pick.zoneCount}区)贴敌(${enemy.neighbors})"
            pick != null && pick.choseUpperZone -> "上方蓝区(${pick.zoneCount}区)"
            pick != null && enemy != null -> "蓝区贴敌(${enemy.neighbors})"
            pick != null -> "蓝区内部"
            enemy != null -> "敌方目标(${enemy.neighbors})"
            else -> "战场兜底"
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
                // Force stop via shell isn't exposed; go home via keyevent 3 and relaunch.
                ShizukuController.back()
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
        activeMethod = config.controllerType
        if (activeMethod == ControlMethod.ACCESSIBILITY && !RumbleAccessibilityService.isConnected) {
            onSnapshot(latestSnapshot.copy(running = false, status = "请先开启无障碍服务"))
            return
        }
        if (activeMethod == ControlMethod.SHIZUKU && !ShizukuController.hasPermission()) {
            onSnapshot(latestSnapshot.copy(running = false, status = "请先授权 Shizuku"))
            return
        }
        val previousJob = job
        val initialStats = configStore.loadStatistics()
        val currentRunJob = scope.launch {
            previousJob?.cancel()
            previousJob?.join()
            if (activeMethod == ControlMethod.SHIZUKU && !ShizukuController.ensureReady()) {
                val err = latestSnapshot.copy(running = false, status = "Shizuku 服务连接失败")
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
                onSnapshot = { snapshot ->
                    latestSnapshot = snapshot
                    val now = System.currentTimeMillis()
                    if (!snapshot.running || now - lastSavedStatsMs >= 1000L) {
                        lastSavedStatsMs = now
                        configStore.saveStatistics(snapshot.statistics)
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
                val err = latestSnapshot.copy(running = false, status = "运行异常：${e.message ?: "未知"}")
                configStore.saveStatistics(err.statistics)
                latestSnapshot = err
                onSnapshot(err)
                onSnapshotGlobal?.invoke(err)
            }
        }
        job = currentRunJob
    }

    fun stop() {
        job?.cancel()
        job = null
        configStore.saveStatistics(latestSnapshot.statistics)
        val stopped = latestSnapshot.copy(running = false, status = "已停止")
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
