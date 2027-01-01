# 魔兽大作战小助手（Android 版）

[English](Readme.md) | 中文

面向 **《魔兽大作战》（Warcraft Rumble）** 的 Android 独立自动化辅助工具，安装到手机、平板或模拟器即可直接运行，无需连接电脑或外部 ADB。

> 下载安装包：[GitHub Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest)

---

## 核心功能

- **双控制方式二选一**：
  - **Shizuku（推荐）**：通过 shell 通道直连截图与 60Hz 弧线触控注入，**无录屏授权弹窗**，更流畅稳定。
  - **无障碍手势**：无需 Shizuku；Android 11+ 直接使用系统 `AccessibilityService.takeScreenshot()` 原生截屏（**无录屏权限弹窗**），Android 8–10 自动回退兼容。
- **双交互模式 & 贴边隐藏悬浮窗**：
  - **悬浮窗模式**：魔兽盾牌悬浮球 + 可展开迷你面板；将悬浮球拖到屏幕最左或最右侧即可**贴边隐藏**成细半透明手势条，向内轻滑或轻点即可呼出，并已做系统侧滑返回手势排除。
  - **通知栏模式**：无需悬浮窗权限，下拉通知栏即可直接开始 / 停止 / 退出。
- **中英文双语界面与 OCR 识别（`中文` / `English`）**：
  - 主界面、悬浮窗、通知栏支持即时切换中英文；切换为英文时自动启用 ML Kit 专用拉丁识别引擎与官方英文游戏词库，结合有限容错匹配与结构/视觉兜底，防止偶发 OCR 错字卡住。
- **全流程自动执行与战术出牌**：
  - 支持 **自动（优先任务，做完转竞技）**、**普通任务 (PVE)**、**弧光任务**、**竞技 (PVP)** 及 **万圣节 / 冬幕节 / 阿尔萨斯** 合作模式。
  - 自动轮换任务、战败退回世界地图重选、严格屏蔽地图上方每日奖励 `领取奖励!`/`Claim Reward!`、点击地图路线切换箭头、自动处理经验书与主将/士兵选择。
  - 识别蓝区部署区、金矿、矿工/棋子定位与敌方血条/角标，支持左上角基地血量动态监控与「基地优先防御 + 定时前线巡检」。
- **实时战况统计**：
  - 记录总场次、胜/负（分开统计竞技 `P` 与任务 `E`）、胜率、运行时间、经验与弧光（通过闪电图标精确区分），本地持久化保存，仅手动点击「清零」重置。
- **长时间挂机稳定**：
  - 使用 `specialUse` 前台服务类型，规避 Android 15 对 `dataSync` 的 6 小时超时限制。

---

## 下载与安装（ABI 分包）

在 [GitHub Releases](https://github.com/lucklyt/warcraft-rumble-bot/releases/latest) 选择对应安装包：

| 文件后缀 | 适用设备 |
|---|---|
| `-arm64-v8a.apk` | 主流 64 位 Android 手机 / 平板（**推荐**） |
| `-armeabi-v7a.apk` | 老旧 32 位 Android 设备 |
| `-x86_64.apk` | 64 位模拟器（如 BlueStacks、MuMu） |
| `-universal.apk` | 通用包（包含以上全部架构） |

---

## 使用步骤

1. 安装 APK 并授予 **通知权限**（使用悬浮窗模式时另需授予 **悬浮窗权限**）。
2. 根据游戏语言选择 **语言 / Language**（`中文` 或 `English`），并选择 **控制方式**（`Shizuku` 或 `无障碍手势`）与 **交互方式**（`悬浮窗` 或 `通知栏`）。
3. 完成授权：
   - **Shizuku 模式**：先启动 Shizuku 并授权本应用。
   - **无障碍模式**：在系统设置中开启「魔兽大作战小助手」无障碍服务。
4. 选择作战模式 → 点击 **启动悬浮助手**（或 **启动通知栏助手**）→ 切换到游戏 → 点击悬浮球展开后点 **开始**（随时可将悬浮球拖至屏幕两侧边缘隐藏）。
5. **挂机提示**：在系统电池/应用管理中开启 **允许后台运行 / 自启动 / 无限制耗电**，防止被省电策略清理。

---

## 本地构建

环境要求：**JDK 17**、**Android SDK 35**。

```bash
cd android
./gradlew testDebugUnitTest   # 运行单元测试
./gradlew assembleDebug       # 构建 Debug APK
./gradlew assembleRelease     # 构建 Release APK
```

输出位于 `android/app/build/outputs/apk/`。

---

## 仓库自动化（CI）

GitHub Actions 工作流：[.github/workflows/android-release.yml](.github/workflows/android-release.yml)

- 发布 `v*` GitHub Release 时自动构建签名后的 Android 分包与通用 APK 并挂载至 Release 附件。
- 也支持在 Actions 页面通过 `workflow_dispatch` 手动触发构建。

---

## 免责声明

本项目仅供学习与自动化技术研究交流使用，使用前请自行评估相关风险并遵守游戏服务条款。
