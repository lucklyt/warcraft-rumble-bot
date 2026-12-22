# Rumble Android (MVP)

脱离电脑 ADB，在安卓手机本机直接控制《魔兽大作战》（`com.blizzard.arc`）的原生 Kotlin MVP 工程。

## 目录结构

```
android/
├── app/src/main/
│   ├── assets/energy/digits/        # 0–10 离线能量/费用字形模板（来自仓库 static/energy/digits/）
│   ├── java/com/rumblebot/android/
│   │   ├── core/                    # 从 native/Core/ 移植的纯算法与战斗状态机
│   │   │   ├── Geometry.kt          # PointD / SizeD / RectD
│   │   │   ├── Frame.kt             # RGBA 帧与自动黑边裁剪 contentBounds
│   │   │   ├── VisualLayout.kt      # PixelComponents / HUDLocator / PlacementPlanner / PlacementTracker
│   │   │   ├── DeploymentOverlay.kt # 蓝色部署区距离场检测
│   │   │   ├── EnemyTargetPlanner.kt# 敌方血条/等级徽章聚类目标规划
│   │   │   ├── CombatPerception.kt  # EnergyRecognizer / CardRecognizer / DeploymentPolicy
│   │   │   └── BattleEngine.kt      # 有界单场战斗循环（严格 0→1→2→3 轮转与能量等待）
│   │   ├── service/                 # 安卓系统服务层
│   │   │   ├── RumbleAccessibilityService.kt # dispatchGesture + continueStroke 分段拖拽
│   │   │   ├── ScreenCaptureService.kt       # 前台服务 + MediaProjection + ImageReader
│   │   │   ├── OverlayController.kt          # 可拖动悬浮控制条
│   │   │   └── BotController.kt              # 连接截屏、手势与 BattleEngine
│   │   └── MainActivity.kt          # 权限检测与启动界面
│   ├── res/                         # 布局、文案、主题、无障碍服务配置
│   └── AndroidManifest.xml
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

## 本地构建 APK

1. 使用 **Android Studio**（建议 Ladybug / Meerkat 或更新版本）直接打开 `android/` 目录，等待 Gradle 同步完成。
2. 确认 Gradle 使用 **JDK 17**（本机默认若为更高版本 JDK，可在 Android Studio Settings → Build, Execution, Deployment → Build Tools → Gradle 中切换为 JetBrains Runtime 17/21）。
3. 连接安卓真机或点击 `Build → Build Bundle(s) / APK(s) → Build APK(s)` 生成调试包。

## 手机端使用步骤

1. 安装 APK 后打开 **Rumble 助手**。
2. 开启 **无障碍手势服务**（无需 Root）。
3. 开启 **悬浮窗权限**。
4. 点击 **启动悬浮助手（授权录屏）**，允许系统投屏捕获。
5. 切换到《魔兽大作战》进入战斗，点击悬浮条上的 **开始**。

## 当前 MVP 范围

- ✅ 免 Root / 免电脑 ADB，单机运行
- ✅ 动态分辨率与黑边自适应（不写死屏幕坐标）
- ✅ 离线 0–10 能量/费用模板匹配
- ✅ 严格 1→2→3→4 卡牌轮转与能量等待
- ✅ 分段按住手势探测蓝色部署区 / 敌方目标集群
- ✅ 单场战斗超时（390s）与离开战场（18s）自动停止
- ⏳ 暂未包含：OCR 菜单导航、活动模式选择、定时调度、ML Kit 文字识别（后续可扩展）
