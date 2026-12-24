# 魔兽大作战小助手（Warcraft Rumble Bot）

面向 **《魔兽大作战》（Warcraft Rumble）** 的自动化辅助工具，提供 **Android 独立版（免电脑直连）**、**macOS 原生版** 以及 **Swift CLI / Agent Skills**。

> 下载安装包：[GitHub Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest)

---

## Android 独立版（推荐，免电脑）

安装到手机、平板或模拟器后即可直接控制本机游戏，无需连接电脑或外部 ADB。

### 核心功能
- **双控制模式二选一**：
  - **Shizuku（推荐）**：通过 shell 通道直连截图与 60Hz 弧线触控注入，**无录屏授权弹窗**，更流畅稳定。
  - **无障碍手势**：使用 Android 无障碍服务 + 屏幕录制权限，兼容未安装 Shizuku 的设备。
- **全流程自动执行**：支持普通任务、PvP 竞技、弧光任务、冬幕节/万圣节等活动模式，自动识图进战、严格轮转出牌、结算与领奖（含领奖失败弹窗兼容）。
- **智能部署与敌情识别**：
  - 多部署区 8 邻域识别，优先选择靠上的已占领集合石/防御塔部署区前沿。
  - 识别敌方满血/残血血条、等级角标与警报头像，优先就近防守；基地无近敌时自动往返巡检前线。
  - 兼容减费绿色费用数字与拟人化平滑弧线拖动。
- **实时战况统计**：总场次、胜/负、运行时间、经验与弧光分开记录（通过闪电图标精确区分，兼容 OCR 吞字），数据本地持久化保存，仅手动点击「清零」重置。
- **游戏原生风格 UI**：3D 盾牌悬浮球 + 可展开迷你状态面板 + 游戏风格自定义弹窗。
- **长时间挂机稳定**：使用 `specialUse` 前台服务类型，规避 Android 15 对 `dataSync` 的 6 小时超时闪退限制。

### 下载与安装（ABI 分包）
在 [Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest) 选择对应安装包：

| 文件后缀 | 适用设备 |
|---|---|
| `-arm64-v8a.apk` | 主流 64 位 Android 手机 / 平板（**推荐，体积约 21 MB**） |
| `-armeabi-v7a.apk` | 老旧 32 位 Android 设备 |
| `-x86_64.apk` | 64 位模拟器（如 BlueStacks） |
| `-universal.apk` | 通用包（包含以上全部架构） |

### 使用步骤
1. 安装 APK 并授予 **悬浮窗权限**（及通知权限）。
2. 选择控制方式：
   - **Shizuku 模式**：先启动 Shizuku 并授权本应用。
   - **无障碍模式**：在系统设置中开启「魔兽大作战小助手」无障碍服务。
3. 在首页选择作战模式 → 点击「启动悬浮助手」→ 切换到游戏 → 点击悬浮球展开后点「开始」。
4. 挂机提示：在系统电池/应用管理中开启 **允许后台运行 / 自启动 / 无限制耗电**，防止被系统省电策略清理。

---

## macOS 原生版与 Swift CLI

面向 macOS 14+（Apple Silicon）+ 安卓模拟器（默认 BlueStacks `hd-adb`）场景，支持图形界面（`.dmg`）与命令行 / AI Agent 调用。

```bash
# 使用 Swift CLI（自动增量编译）
./rumble help
./rumble doctor
```

- 仓库入口说明：[AGENTS.md](AGENTS.md)
- 活动技能定义：[.agents/skills/warcraft-rumble](.agents/skills/warcraft-rumble/SKILL.md)
- 单元测试：`swift test --package-path native`

---

## 本地构建

### Android
环境要求：JDK 17、Android SDK 35。

```bash
cd android
./gradlew assembleDebug    # 或 assembleRelease
```

输出位于 `android/app/build/outputs/apk/`。

### macOS
```bash
./scripts/build_native_macos.sh
```

---

## 仓库自动化（CI）

GitHub Actions 工作流：[android-release.yml](.github/workflows/android-release.yml)

- 发布 GitHub Release（`v*` tag）时自动构建签名后的 Android 分包 + 通用 APK 与 macOS `.dmg` 安装包，并挂载至 Release 附件。
- 也支持在 Actions 页面通过 `workflow_dispatch` 手动触发构建。

---

## 免责声明

本项目仅供学习与自动化技术研究交流使用，使用前请自行评估相关风险并遵守游戏服务条款。
