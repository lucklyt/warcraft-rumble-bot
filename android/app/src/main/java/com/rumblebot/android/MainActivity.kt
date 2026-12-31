package com.rumblebot.android

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.rumblebot.android.core.BotMode
import com.rumblebot.android.core.ConfigStore
import com.rumblebot.android.core.ControlMethod
import com.rumblebot.android.core.EngineConfig
import com.rumblebot.android.core.EngineSnapshot
import com.rumblebot.android.core.UiMode
import com.rumblebot.android.service.BotController
import com.rumblebot.android.service.RumbleAccessibilityService
import com.rumblebot.android.service.ScreenCaptureService
import com.rumblebot.android.shizuku.ShizukuController
import com.rumblebot.android.shizuku.ShizukuStatus
import com.rumblebot.android.ui.WarcraftTheme

class MainActivity : AppCompatActivity() {

    private lateinit var configStore: ConfigStore
    private lateinit var tvServiceBadge: TextView
    private lateinit var tvStatBattles: TextView
    private lateinit var tvStatRecord: TextView
    private lateinit var tvStatRecordSub: TextView
    private lateinit var tvStatElapsed: TextView
    private lateinit var tvStatExp: TextView
    private lateinit var tvStatArc: TextView
    private lateinit var tvLastLog: TextView
    private lateinit var btnAccessibility: Button
    private lateinit var btnOverlay: Button
    private lateinit var btnMethodAccessibility: Button
    private lateinit var btnMethodShizuku: Button
    private lateinit var btnUiOverlay: Button
    private lateinit var btnUiNotification: Button
    private lateinit var btnServiceToggle: Button
    private lateinit var spinnerMode: Spinner

    private val modes = BotMode.entries
    private var selectedControlMethod: ControlMethod = ControlMethod.ACCESSIBILITY
    private var selectedUiMode: UiMode = UiMode.OVERLAY

    private val projectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                saveConfigFromUI(silent = true)
                val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_START
                    putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                    putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
                }
                ContextCompat.startForegroundService(this, serviceIntent)
                Toast.makeText(this, "悬浮助手已启动，请切换到《魔兽大作战》", Toast.LENGTH_SHORT).show()
                refreshStatus()
            } else {
                Toast.makeText(this, "未授予录屏权限，无法启动识别", Toast.LENGTH_SHORT).show()
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            startOverlayService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        configStore = ConfigStore(this)

        tvServiceBadge = findViewById(R.id.tvServiceBadge)
        tvStatBattles = findViewById(R.id.tvStatBattles)
        tvStatRecord = findViewById(R.id.tvStatRecord)
        tvStatRecordSub = findViewById(R.id.tvStatRecordSub)
        tvStatElapsed = findViewById(R.id.tvStatElapsed)
        tvStatExp = findViewById(R.id.tvStatExp)
        tvStatArc = findViewById(R.id.tvStatArc)
        tvLastLog = findViewById(R.id.tvLastLog)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnMethodAccessibility = findViewById(R.id.btnMethodAccessibility)
        btnMethodShizuku = findViewById(R.id.btnMethodShizuku)
        btnUiOverlay = findViewById(R.id.btnUiOverlay)
        btnUiNotification = findViewById(R.id.btnUiNotification)
        btnServiceToggle = findViewById(R.id.btnServiceToggle)
        spinnerMode = findViewById(R.id.spinnerMode)

        ShizukuController.init(this)
        applyGameTheme()

        val adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            modes.map { it.label }
        )
        adapter.setDropDownViewResource(R.layout.spinner_item)
        spinnerMode.adapter = adapter

        loadConfigToUI()

        findViewById<Button>(R.id.btnSaveConfig).setOnClickListener {
            saveConfigFromUI(silent = false)
        }

        findViewById<Button>(R.id.btnResetStats).setOnClickListener {
            if (ScreenCaptureService.isRunning && BotController.latestSnapshot.running) {
                Toast.makeText(this, "请先停止运行再清零统计", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            WarcraftTheme.showConfirmDialog(
                context = this,
                title = "清零战况统计",
                message = "确定要将所有场次、胜负、经验、弧光和运行时间清零吗？",
                confirmText = "确定清零",
                cancelText = "取消"
            ) {
                configStore.resetStatistics()
                BotController.resetCachedStatistics()
                renderSnapshot(BotController.latestSnapshot)
                Toast.makeText(this, "统计数据已清零", Toast.LENGTH_SHORT).show()
            }
        }

        btnMethodAccessibility.setOnClickListener {
            selectedControlMethod = ControlMethod.ACCESSIBILITY
            saveConfigFromUI(silent = true)
            updateMethodButtons()
            refreshStatus()
        }

        btnMethodShizuku.setOnClickListener {
            selectedControlMethod = ControlMethod.SHIZUKU
            saveConfigFromUI(silent = true)
            updateMethodButtons()
            refreshStatus()
        }

        btnUiOverlay.setOnClickListener {
            selectedUiMode = UiMode.OVERLAY
            saveConfigFromUI(silent = true)
            updateUiModeButtons()
            refreshStatus()
        }

        btnUiNotification.setOnClickListener {
            selectedUiMode = UiMode.NOTIFICATION
            saveConfigFromUI(silent = true)
            updateUiModeButtons()
            refreshStatus()
        }

        btnAccessibility.setOnClickListener {
            if (selectedControlMethod == ControlMethod.SHIZUKU) {
                val st = ShizukuController.status(this)
                when (st) {
                    ShizukuStatus.NOT_INSTALLED ->
                        Toast.makeText(this, "请先安装 Shizuku 应用", Toast.LENGTH_SHORT).show()
                    ShizukuStatus.NOT_RUNNING ->
                        ShizukuController.openShizukuApp()
                    ShizukuStatus.NO_PERMISSION ->
                        ShizukuController.requestPermission()
                    ShizukuStatus.CONNECTING ->
                        ShizukuController.bindServiceIfPossible()
                    ShizukuStatus.READY ->
                        Toast.makeText(this, "Shizuku 已就绪", Toast.LENGTH_SHORT).show()
                }
            } else {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        btnOverlay.setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                startActivity(intent)
            } else {
                Toast.makeText(this, "悬浮窗权限已开启", Toast.LENGTH_SHORT).show()
            }
        }

        btnServiceToggle.setOnClickListener {
            if (ScreenCaptureService.isRunning) {
                val stopIntent = Intent(this, ScreenCaptureService::class.java).apply {
                    action = ScreenCaptureService.ACTION_STOP
                }
                startService(stopIntent)
                refreshStatus()
            } else {
                if (selectedUiMode == UiMode.OVERLAY && !Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "请先开启悬浮窗权限，或切换为「通知栏」模式", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (selectedControlMethod == ControlMethod.ACCESSIBILITY) {
                    if (!RumbleAccessibilityService.isConnected) {
                        Toast.makeText(this, "请先开启无障碍手势服务", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                } else {
                    if (!ShizukuController.hasPermission()) {
                        Toast.makeText(this, "请先启动并授权 Shizuku", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                }
                saveConfigFromUI(silent = true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startOverlayService()
                }
            }
        }

        findViewById<Button>(R.id.btnLaunchGame).setOnClickListener {
            saveConfigFromUI(silent = true)
            val launch = packageManager.getLaunchIntentForPackage(GAME_PACKAGE)
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "未检测到《魔兽大作战》($GAME_PACKAGE)", Toast.LENGTH_SHORT).show()
            }
        }
        handleAutoStartIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAutoStartIntent(intent)
    }

    private fun handleAutoStartIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("auto_start_bot", false) != true) return
        val action = when {
            selectedControlMethod == ControlMethod.SHIZUKU -> {
                ShizukuController.bindServiceIfPossible()
                ScreenCaptureService.ACTION_START_SHIZUKU
            }
            selectedControlMethod == ControlMethod.ACCESSIBILITY &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                RumbleAccessibilityService.isConnected ->
                ScreenCaptureService.ACTION_START_ACCESSIBILITY
            else -> return
        }
        val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
            this.action = action
            putExtra(ScreenCaptureService.EXTRA_AUTO_RUN, true)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        packageManager.getLaunchIntentForPackage(GAME_PACKAGE)?.let { launch ->
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launch)
        }
        finish()
    }

    private fun applyGameTheme() {
        WarcraftTheme.applyPanel(findViewById(R.id.panelStats))
        WarcraftTheme.applyPanelInset(findViewById(R.id.statTileBattles))
        WarcraftTheme.applyPanelInset(findViewById(R.id.statTileWinRate))
        WarcraftTheme.applyPanelInset(findViewById(R.id.statTileElapsed))
        WarcraftTheme.applyPanelInset(findViewById(R.id.statTileExp))
        WarcraftTheme.applyPanelInset(findViewById(R.id.statTileArc))
        WarcraftTheme.applyInputInset(tvLastLog)
        WarcraftTheme.styleButton(findViewById(R.id.btnResetStats), R.drawable.game_btn_neutral, WarcraftTheme.PARCHMENT, edgeDp = 7f)

        WarcraftTheme.applyWoodPanel(findViewById(R.id.panelConfig))
        WarcraftTheme.applyInputInset(spinnerMode)
        WarcraftTheme.styleButton(findViewById(R.id.btnSaveConfig), R.drawable.game_btn_neutral, WarcraftTheme.PARCHMENT, edgeDp = 9f)

        WarcraftTheme.applyPanel(findViewById(R.id.panelActions))
        WarcraftTheme.styleButton(btnServiceToggle, R.drawable.game_btn_gold, WarcraftTheme.PARCHMENT, edgeDp = 12f)
        WarcraftTheme.styleButton(findViewById(R.id.btnLaunchGame), R.drawable.game_btn_blue, WarcraftTheme.PARCHMENT, edgeDp = 11f)
        WarcraftTheme.applyInputInset(tvServiceBadge)
    }

    override fun onResume() {
        super.onResume()
        RumbleAccessibilityService.onConnectionChanged = { runOnUiThread { refreshStatus() } }
        ScreenCaptureService.onStateChanged = { runOnUiThread { refreshStatus() } }
        ShizukuController.onStatusChanged = { runOnUiThread { refreshStatus() } }
        BotController.onSnapshotGlobal = { snap -> runOnUiThread { renderSnapshot(snap) } }
        refreshStatus()
        val snap = if (BotController.latestSnapshot.running ||
            BotController.latestSnapshot.statistics.total > 0 ||
            BotController.latestSnapshot.statistics.deployments > 0
        ) {
            BotController.latestSnapshot
        } else {
            BotController.latestSnapshot.copy(statistics = configStore.loadStatistics())
        }
        renderSnapshot(snap)
    }

    override fun onPause() {
        RumbleAccessibilityService.onConnectionChanged = null
        ScreenCaptureService.onStateChanged = null
        ShizukuController.onStatusChanged = null
        BotController.onSnapshotGlobal = null
        super.onPause()
    }

    private fun updateMethodButtons() {
        val isAcc = selectedControlMethod == ControlMethod.ACCESSIBILITY
        WarcraftTheme.styleButton(
            btnMethodAccessibility,
            if (isAcc) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
        WarcraftTheme.styleButton(
            btnMethodShizuku,
            if (!isAcc) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
    }

    private fun updateUiModeButtons() {
        val isOverlay = selectedUiMode == UiMode.OVERLAY
        WarcraftTheme.styleButton(
            btnUiOverlay,
            if (isOverlay) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
        WarcraftTheme.styleButton(
            btnUiNotification,
            if (!isOverlay) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
    }

    private fun loadConfigToUI() {
        val cfg = configStore.load()
        val idx = modes.indexOfFirst { it.code == cfg.mode }.coerceAtLeast(0)
        spinnerMode.setSelection(idx)
        selectedControlMethod = cfg.controllerType
        selectedUiMode = cfg.uiControlMode
        updateMethodButtons()
        updateUiModeButtons()
    }

    private fun saveConfigFromUI(silent: Boolean) {
        val selected = modes.getOrElse(spinnerMode.selectedItemPosition) { BotMode.PVE }
        configStore.save(
            EngineConfig(
                mode = selected.code,
                controlMethod = selectedControlMethod.code,
                uiMode = selectedUiMode.code
            )
        )
        if (!silent) {
            Toast.makeText(
                this,
                "已保存：${selected.label} · ${selectedControlMethod.label} · ${selectedUiMode.label}",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun isAccessibilityEnabledInSettings(): Boolean {
        val expected = "$packageName/${RumbleAccessibilityService::class.java.name}"
        val enabled = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return enabled.split(':').any { it.equals(expected, ignoreCase = true) }
    }

    private fun startOverlayService() {
        val hint = if (selectedUiMode == UiMode.NOTIFICATION) {
            "通知栏助手已启动，下拉通知栏可随时开始/停止"
        } else {
            "悬浮助手已启动，请切换到《魔兽大作战》"
        }
        if (selectedControlMethod == ControlMethod.SHIZUKU) {
            // Shizuku captures directly via privileged `screencap` — no screen-recording popup needed!
            ShizukuController.bindServiceIfPossible()
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START_SHIZUKU
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
            refreshStatus()
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Android 11+ AccessibilityService uses takeScreenshot() — no MediaProjection popup needed!
            val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
                action = ScreenCaptureService.ACTION_START_ACCESSIBILITY
            }
            ContextCompat.startForegroundService(this, serviceIntent)
            Toast.makeText(this, hint, Toast.LENGTH_SHORT).show()
            refreshStatus()
        } else {
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(manager.createScreenCaptureIntent())
        }
    }

    private fun refreshStatus() {
        val accOk = RumbleAccessibilityService.isConnected
        val accEnabled = isAccessibilityEnabledInSettings()
        val overlayOk = Settings.canDrawOverlays(this)
        val running = ScreenCaptureService.isRunning

        if (selectedControlMethod == ControlMethod.SHIZUKU) {
            val shizukuStatus = ShizukuController.status(this)
            btnAccessibility.text = shizukuStatus.label
            WarcraftTheme.styleButton(
                btnAccessibility,
                if (shizukuStatus == ShizukuStatus.READY) R.drawable.game_btn_green else R.drawable.game_btn_neutral,
                WarcraftTheme.PARCHMENT,
                edgeDp = 10f
            )
        } else {
            btnAccessibility.text = when {
                accOk -> "无障碍：已连接"
                accEnabled -> "无障碍：连接中"
                else -> "1. 开启无障碍"
            }
            WarcraftTheme.styleButton(
                btnAccessibility,
                if (accOk) R.drawable.game_btn_green else R.drawable.game_btn_neutral,
                WarcraftTheme.PARCHMENT,
                edgeDp = 10f
            )
        }

        if (selectedUiMode == UiMode.NOTIFICATION) {
            btnOverlay.visibility = View.GONE
        } else {
            btnOverlay.visibility = View.VISIBLE
            btnOverlay.text = if (overlayOk) "悬浮窗：已开启" else "2. 开启悬浮窗"
            WarcraftTheme.styleButton(
                btnOverlay,
                if (overlayOk) R.drawable.game_btn_green else R.drawable.game_btn_neutral,
                WarcraftTheme.PARCHMENT,
                edgeDp = 10f
            )
        }

        btnServiceToggle.text = when {
            running && selectedUiMode == UiMode.NOTIFICATION -> "停止通知栏助手"
            running -> "停止悬浮助手"
            selectedUiMode == UiMode.NOTIFICATION -> "启动通知栏助手"
            else -> "启动悬浮助手"
        }
        WarcraftTheme.styleButton(
            btnServiceToggle,
            if (running) R.drawable.game_btn_red else R.drawable.game_btn_gold,
            WarcraftTheme.PARCHMENT,
            edgeDp = 12f
        )

        tvServiceBadge.text = if (running) "● 运行中" else "○ 待机"
        tvServiceBadge.setTextColor(if (running) WarcraftTheme.SUCCESS else WarcraftTheme.MUTED)
    }

    private fun renderSnapshot(snap: EngineSnapshot) {
        val st = snap.statistics
        tvStatBattles.text = st.total.toString()
        tvStatRecord.text = "${st.wins} / ${st.losses}"
        if (st.hasModeSplit) {
            tvStatRecordSub.visibility = View.VISIBLE
            tvStatRecordSub.text = st.modeBreakdownShort
        } else {
            tvStatRecordSub.visibility = View.GONE
        }
        tvStatElapsed.text = st.elapsedText
        tvStatExp.text = st.experience.toString()
        tvStatArc.text = st.arcEnergy.toString()

        val splitPart = if (st.hasModeSplit) " · ${st.modeBreakdownFull}" else ""
        val extraOutcome = if (st.draws > 0 || st.unknown > 0) {
            " · 平${st.draws} 未识别${st.unknown}"
        } else ""
        val logPart = if (snap.lastLog.isNotEmpty()) "\n${snap.lastLog}" else ""
        tvLastLog.text = "状态：${snap.status} · 胜率 ${st.winRateText}$splitPart$extraOutcome$logPart"
    }

    companion object {
        private const val GAME_PACKAGE = "com.blizzard.arc"
    }
}
