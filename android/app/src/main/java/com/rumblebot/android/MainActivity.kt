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
import com.rumblebot.android.core.AppLanguage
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
    private lateinit var tvAppTitle: TextView
    private lateinit var tvStatsHeader: TextView
    private lateinit var tvLabelBattles: TextView
    private lateinit var tvLabelRecord: TextView
    private lateinit var tvLabelElapsed: TextView
    private lateinit var tvLabelExp: TextView
    private lateinit var tvLabelArc: TextView
    private lateinit var tvLabelMode: TextView
    private lateinit var tvLabelControl: TextView
    private lateinit var tvLabelUiMode: TextView
    private lateinit var tvLabelLanguage: TextView
    private lateinit var tvServiceBadge: TextView
    private lateinit var tvStatBattles: TextView
    private lateinit var tvStatRecord: TextView
    private lateinit var tvStatRecordSub: TextView
    private lateinit var tvStatElapsed: TextView
    private lateinit var tvStatExp: TextView
    private lateinit var tvStatArc: TextView
    private lateinit var tvLastLog: TextView
    private lateinit var btnResetStats: Button
    private lateinit var btnSaveConfig: Button
    private lateinit var btnLaunchGame: Button
    private lateinit var btnAccessibility: Button
    private lateinit var btnOverlay: Button
    private lateinit var btnMethodAccessibility: Button
    private lateinit var btnMethodShizuku: Button
    private lateinit var btnUiOverlay: Button
    private lateinit var btnUiNotification: Button
    private lateinit var btnLangZh: Button
    private lateinit var btnLangEn: Button
    private lateinit var btnServiceToggle: Button
    private lateinit var spinnerMode: Spinner

    private val modes = BotMode.entries
    private var selectedControlMethod: ControlMethod = ControlMethod.ACCESSIBILITY
    private var selectedUiMode: UiMode = UiMode.OVERLAY
    private var selectedLanguage: AppLanguage = AppLanguage.ZH

    private fun isEn(): Boolean = selectedLanguage.isEnglish
    private fun tr(zh: String, en: String): String = if (isEn()) en else zh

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
                Toast.makeText(this, tr("悬浮助手已启动，请切换到《魔兽大作战》", "Overlay started, switch to Warcraft Rumble"), Toast.LENGTH_SHORT).show()
                refreshStatus()
            } else {
                Toast.makeText(this, tr("未授予录屏权限，无法启动识别", "Screen capture permission denied"), Toast.LENGTH_SHORT).show()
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

        tvAppTitle = findViewById(R.id.tvAppTitle)
        tvStatsHeader = findViewById(R.id.tvStatsHeader)
        tvLabelBattles = findViewById(R.id.tvLabelBattles)
        tvLabelRecord = findViewById(R.id.tvLabelRecord)
        tvLabelElapsed = findViewById(R.id.tvLabelElapsed)
        tvLabelExp = findViewById(R.id.tvLabelExp)
        tvLabelArc = findViewById(R.id.tvLabelArc)
        tvLabelMode = findViewById(R.id.tvLabelMode)
        tvLabelControl = findViewById(R.id.tvLabelControl)
        tvLabelUiMode = findViewById(R.id.tvLabelUiMode)
        tvLabelLanguage = findViewById(R.id.tvLabelLanguage)
        tvServiceBadge = findViewById(R.id.tvServiceBadge)
        tvStatBattles = findViewById(R.id.tvStatBattles)
        tvStatRecord = findViewById(R.id.tvStatRecord)
        tvStatRecordSub = findViewById(R.id.tvStatRecordSub)
        tvStatElapsed = findViewById(R.id.tvStatElapsed)
        tvStatExp = findViewById(R.id.tvStatExp)
        tvStatArc = findViewById(R.id.tvStatArc)
        tvLastLog = findViewById(R.id.tvLastLog)
        btnResetStats = findViewById(R.id.btnResetStats)
        btnSaveConfig = findViewById(R.id.btnSaveConfig)
        btnLaunchGame = findViewById(R.id.btnLaunchGame)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        btnOverlay = findViewById(R.id.btnOverlay)
        btnMethodAccessibility = findViewById(R.id.btnMethodAccessibility)
        btnMethodShizuku = findViewById(R.id.btnMethodShizuku)
        btnUiOverlay = findViewById(R.id.btnUiOverlay)
        btnUiNotification = findViewById(R.id.btnUiNotification)
        btnLangZh = findViewById(R.id.btnLangZh)
        btnLangEn = findViewById(R.id.btnLangEn)
        btnServiceToggle = findViewById(R.id.btnServiceToggle)
        spinnerMode = findViewById(R.id.spinnerMode)

        ShizukuController.init(this)
        applyGameTheme()

        loadConfigToUI()
        applyLanguage()

        btnSaveConfig.setOnClickListener {
            saveConfigFromUI(silent = false)
        }

        btnResetStats.setOnClickListener {
            if (ScreenCaptureService.isRunning && BotController.latestSnapshot.running) {
                Toast.makeText(this, tr("请先停止运行再清零统计", "Stop the bot before resetting stats"), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            WarcraftTheme.showConfirmDialog(
                context = this,
                title = tr("清零战况统计", "Reset Statistics"),
                message = tr("确定要将所有场次、胜负、经验、弧光和运行时间清零吗？", "Clear all battles, wins/losses, XP, Arc Energy, and runtime?"),
                confirmText = tr("确定清零", "Reset"),
                cancelText = tr("取消", "Cancel")
            ) {
                configStore.resetStatistics()
                BotController.resetCachedStatistics()
                renderSnapshot(BotController.latestSnapshot)
                Toast.makeText(this, tr("统计数据已清零", "Statistics cleared"), Toast.LENGTH_SHORT).show()
            }
        }

        btnLangZh.setOnClickListener {
            selectedLanguage = AppLanguage.ZH
            saveConfigFromUI(silent = true)
            applyLanguage()
            Toast.makeText(this, "已切换为中文（默认识别中文游戏界面）", Toast.LENGTH_SHORT).show()
        }

        btnLangEn.setOnClickListener {
            selectedLanguage = AppLanguage.EN
            saveConfigFromUI(silent = true)
            applyLanguage()
            Toast.makeText(this, "Switched to English (Game OCR: English)", Toast.LENGTH_SHORT).show()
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
                        Toast.makeText(this, tr("请先安装 Shizuku 应用", "Install Shizuku app first"), Toast.LENGTH_SHORT).show()
                    ShizukuStatus.NOT_RUNNING ->
                        ShizukuController.openShizukuApp()
                    ShizukuStatus.NO_PERMISSION ->
                        ShizukuController.requestPermission()
                    ShizukuStatus.CONNECTING ->
                        ShizukuController.bindServiceIfPossible()
                    ShizukuStatus.READY ->
                        Toast.makeText(this, tr("Shizuku 已就绪", "Shizuku is ready"), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, tr("悬浮窗权限已开启", "Overlay permission granted"), Toast.LENGTH_SHORT).show()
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
                    Toast.makeText(this, tr("请先开启悬浮窗权限，或切换为「通知栏」模式", "Enable Overlay permission or switch to Notification"), Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (selectedControlMethod == ControlMethod.ACCESSIBILITY) {
                    if (!RumbleAccessibilityService.isConnected) {
                        Toast.makeText(this, tr("请先开启无障碍手势服务", "Enable Accessibility Service first"), Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                } else {
                    if (!ShizukuController.hasPermission()) {
                        Toast.makeText(this, tr("请先启动并授权 Shizuku", "Start and grant Shizuku first"), Toast.LENGTH_SHORT).show()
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
                Toast.makeText(this, tr("未检测到《魔兽大作战》($GAME_PACKAGE)", "Warcraft Rumble ($GAME_PACKAGE) not installed"), Toast.LENGTH_SHORT).show()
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

    private fun updateLanguageButtons() {
        val isZh = !selectedLanguage.isEnglish
        WarcraftTheme.styleButton(
            btnLangZh,
            if (isZh) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
        WarcraftTheme.styleButton(
            btnLangEn,
            if (!isZh) R.drawable.game_btn_gold else R.drawable.game_btn_neutral,
            WarcraftTheme.PARCHMENT,
            edgeDp = 9f
        )
    }

    private fun applyLanguage() {
        val savedSelection = spinnerMode.selectedItemPosition.takeIf { it >= 0 }
            ?: modes.indexOfFirst { it.code == configStore.load().mode }.coerceAtLeast(0)
        val adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            modes.map { it.label(selectedLanguage) }
        )
        adapter.setDropDownViewResource(R.layout.spinner_item)
        spinnerMode.adapter = adapter
        spinnerMode.setSelection(savedSelection.coerceIn(0, modes.lastIndex))

        tvAppTitle.text = tr("魔兽大作战小助手", "Warcraft Rumble Bot")
        tvStatsHeader.text = tr("战况统计", "Statistics")
        btnResetStats.text = tr("清零", "Reset")
        tvLabelBattles.text = tr("总场次", "Battles")
        tvLabelRecord.text = tr("胜 / 负", "W / L")
        tvLabelElapsed.text = tr("运行时间", "Runtime")
        tvLabelExp.text = tr("经验", "XP")
        tvLabelArc.text = tr("弧光", "Arc")
        tvLabelMode.text = tr("作战模式", "Mode")
        tvLabelControl.text = tr("控制方式", "Controller")
        btnMethodAccessibility.text = ControlMethod.ACCESSIBILITY.label(selectedLanguage)
        btnMethodShizuku.text = ControlMethod.SHIZUKU.label(selectedLanguage)
        tvLabelUiMode.text = tr("交互方式", "UI Mode")
        btnUiOverlay.text = UiMode.OVERLAY.label(selectedLanguage)
        btnUiNotification.text = UiMode.NOTIFICATION.label(selectedLanguage)
        tvLabelLanguage.text = tr("语言 / Language", "Language / 语言")
        btnSaveConfig.text = tr("保存设置", "Save Settings")
        btnLaunchGame.text = tr("打开《魔兽大作战》", "Launch Warcraft Rumble")

        updateLanguageButtons()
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
        ScreenCaptureService.instance?.refreshLanguage()
    }

    private fun loadConfigToUI() {
        val cfg = configStore.load()
        val idx = modes.indexOfFirst { it.code == cfg.mode }.coerceAtLeast(0)
        selectedControlMethod = cfg.controllerType
        selectedUiMode = cfg.uiControlMode
        selectedLanguage = cfg.appLanguage
        updateMethodButtons()
        updateUiModeButtons()
        updateLanguageButtons()
        if (spinnerMode.adapter != null && idx in 0 until spinnerMode.adapter.count) {
            spinnerMode.setSelection(idx)
        }
    }

    private fun saveConfigFromUI(silent: Boolean) {
        val selected = modes.getOrElse(spinnerMode.selectedItemPosition) { BotMode.PVE }
        configStore.save(
            EngineConfig(
                mode = selected.code,
                controlMethod = selectedControlMethod.code,
                uiMode = selectedUiMode.code,
                language = selectedLanguage.code
            )
        )
        if (!silent) {
            Toast.makeText(
                this,
                tr(
                    "已保存：${selected.label} · ${selectedControlMethod.label(selectedLanguage)} · ${selectedUiMode.label(selectedLanguage)}",
                    "Saved: ${selected.label(selectedLanguage)} · ${selectedControlMethod.label(selectedLanguage)} · ${selectedUiMode.label(selectedLanguage)}"
                ),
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
            tr("通知栏助手已启动，下拉通知栏可随时开始/停止", "Notification bot started; pull down to Start/Stop")
        } else {
            tr("悬浮助手已启动，请切换到《魔兽大作战》", "Overlay started, switch to Warcraft Rumble")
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
            btnAccessibility.text = shizukuStatus.label(selectedLanguage)
            WarcraftTheme.styleButton(
                btnAccessibility,
                if (shizukuStatus == ShizukuStatus.READY) R.drawable.game_btn_green else R.drawable.game_btn_neutral,
                WarcraftTheme.PARCHMENT,
                edgeDp = 10f
            )
        } else {
            btnAccessibility.text = when {
                accOk -> tr("无障碍：已连接", "Accessibility: Connected")
                accEnabled -> tr("无障碍：连接中", "Accessibility: Connecting")
                else -> tr("1. 开启无障碍", "1. Accessibility")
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
            btnOverlay.text = if (overlayOk) tr("悬浮窗：已开启", "Overlay: Granted") else tr("2. 开启悬浮窗", "2. Overlay Perm")
            WarcraftTheme.styleButton(
                btnOverlay,
                if (overlayOk) R.drawable.game_btn_green else R.drawable.game_btn_neutral,
                WarcraftTheme.PARCHMENT,
                edgeDp = 10f
            )
        }

        btnServiceToggle.text = when {
            running && selectedUiMode == UiMode.NOTIFICATION -> tr("停止通知栏助手", "Stop Notification Bot")
            running -> tr("停止悬浮助手", "Stop Overlay Bot")
            selectedUiMode == UiMode.NOTIFICATION -> tr("启动通知栏助手", "Start Notification Bot")
            else -> tr("启动悬浮助手", "Start Overlay Bot")
        }
        WarcraftTheme.styleButton(
            btnServiceToggle,
            if (running) R.drawable.game_btn_red else R.drawable.game_btn_gold,
            WarcraftTheme.PARCHMENT,
            edgeDp = 12f
        )

        tvServiceBadge.text = if (running) tr("● 运行中", "● Running") else tr("○ 待机", "○ Idle")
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

        val splitPart = if (st.hasModeSplit) " · ${st.modeBreakdownFull(selectedLanguage)}" else ""
        val extraOutcome = if (st.draws > 0 || st.unknown > 0) {
            if (isEn()) " · D${st.draws} ?${st.unknown}" else " · 平${st.draws} 未识别${st.unknown}"
        } else ""
        val logPart = if (snap.lastLog.isNotEmpty()) "\n${snap.lastLog}" else ""
        val displayStatus = if (!snap.running && snap.status == "待机") tr("待机", "Idle") else snap.status
        val statusPrefix = tr("状态：", "Status: ")
        val rateLabel = tr("胜率", "Win Rate")
        tvLastLog.text = "$statusPrefix$displayStatus · $rateLabel ${st.winRateText}$splitPart$extraOutcome$logPart"
    }

    companion object {
        private const val GAME_PACKAGE = "com.blizzard.arc"
    }
}
