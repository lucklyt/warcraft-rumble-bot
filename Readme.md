# Python学习实践-简单游戏自动化脚本的实现

## 基本框架

![framework](static/docs/framework.png)

### Adaptor

适配层主要与系统App通信及自动化操控。

* 模拟器上的Android App: 使用ADB进行交互，推荐第三方客户端AdbShell，接口封装度高。如果用官方下载的adb工具，Python中需要通过子进程调用，比较麻烦。ADB协议本身就是跨平台的。
* windows App: 比如想要打开或者关闭模拟器，使用Python子进程运行windows cmd来实现。
* mac app: mac m芯片可原生运行大部分ios app，使用appscript来开启、全屏化及关闭App，使用pyautogui模拟鼠标和键盘自动化控制App。

### Detector

识别层主要检测App当前的状态信息，供上层使用。

* cnocr: 检测画面中的文本信息。
* opencv: 提供图像匹配、图像比较等能力，检测画面是否存在目标图像。
* yolo模型: 目标检测模型，通过数据集进行训练，可提供更精确的目标识别能力。
* 其他诸如APP是否在运行等基础信息。

### Processor

处理层主要根据识别层提供的数据，判断游戏当前的场景(或状态,下文场景状态混用，意思一样)并进行决策执行。

* 游戏中的每个场景(状态)都有一个对应的processor。
* processor会检测当前App是否处于其负责的场景。
* processor运行自己的决策逻辑，最终输出操作指令给适配层执行。

### Schedule

调度层根据游戏流程来编排Processor执行顺序，并处理各种意外情况，保证程序稳定正确运行。

### UI

ui提供图形化的用户操作界面，可以修改配置并启动或关闭程序。

### Config

程序运行时依赖的配置项，可通过UI让用户修改。


## 主要使用的仓库

* [adb-shell](https://github.com/JeffLIrion/adb_shell) ADB的Python实现，和Android模拟器进行交互。
* [PyAutoGUI](https://github.com/asweigart/pyautogui) 纯Python跨平台的GUI自动化工具，可用程序自动控制鼠标和键盘操作。
* [appscript](https://github.com/hhas/appscript/blob/master/py-appscript/README.rst)  高层级用户友好的AppleEvent桥接器，使用Python控制 [AppleScriptable](https://developer.apple.com/documentation/scriptingbridge) Mac应用程序。
* [cnocr](https://github.com/breezedeus/CnOCR) 使用非常便捷的开源ocr框架。
* [opencv-python](https://github.com/opencv/opencv-python) 强大的计算机图像处理引擎的Python SDK。
* [YOLOv8](https://github.com/ultralytics/ultralytics) 上手比较容易地识别模型训练引擎，速度和准确性都非常好。
* [nicegui](https://github.com/zauberzeug/nicegui/) Python的GUI框架，没发现比这个使用更简单的了，基于web技术。
* [pyinstaller](https://github.com/pyinstaller/pyinstaller) 将Python脚本构建成应用程序，支持多平台。
* [pyyaml](https://github.com/yaml/pyyaml) Python读写yaml配置文件。

## 使用方法
### 从源码编译
需要安装Python3.12,运行ps脚本构建GUI应用。
#### windows
构建windows应用程序依赖MSVC工具集，提前[下载](https://visualstudio.microsoft.com/zh-hans/visual-cpp-build-tools/)安装。

在项目根目录下运行以下命令编译构建:
```shell
pip install -r requirements.win.txt
./py_to_exe.ps1
```
编译好的应用在dist目录下，运行warcraft_rumble_bot.exe即可启动。

#### MacOS

原生应用的界面与自动化引擎均为 Swift，不需要 Python、NiceGUI、WebView、ONNX 或 PyInstaller。

```shell
./scripts/build_native_macos.sh
open dist/RumbleNative.app
```

需要 macOS 14+、Swift 工具链，以及运行中的 Android 模拟器。运行页可选择 ADB 或 macOS 后台（实验）。
默认使用 BlueStacks 自带的 `/Applications/BlueStacks.app/Contents/MacOS/hd-adb`；
其他模拟器可在应用“设置…”（⌘,）中选择 Android platform-tools 的 `adb`。
只有一个在线设备时自动选择；多个设备时必须填写序列号。
配置、日志和诊断截图保存在 `~/Library/Application Support/WarcraftRumbleBot/`。
首次启动可读取旧 YAML 的游戏模式、端口和定时时间；之后独立保存为 `native-config.json`。
切换模式后会按当前页面归属逐层返回地图，再进入目标入口；匹配、战斗和结算优先完成。
登录和账号选择页面会等待用户处理，不自动选择游客账号。

⌘R 启动，⌘. 停止；开始任务时自动保存配置。关闭主窗口后可通过菜单栏图标管理任务。
ADB 方式在设备内部截图和输入。macOS 后台方式通过 ScreenCaptureKit 截取指定窗口，
通过 Accessibility 检查窗口、CGEventPostToPid 发送目标进程事件，不使用 ADB。
原生方式需要辅助功能和屏幕录制权限，先手动打开游戏地图或竞技菜单；窗口可被遮挡，不能最小化。
原生方式启动时只测试地图/竞技菜单切换，通过后才开始任务；不支持强制重启 Android 游戏。
**BlueStacks Air 5.21.790.7505 实测：窗口截图正常，后台点击未响应，兼容性测试失败。当前建议使用 ADB。**
失败不会切换成全局鼠标输入或自动退回 ADB。两种方式共用识别、页面导航与严格轮换部署。
应用不内嵌 ADB；使用 ad-hoc 签名，未做 Developer ID 公证。

当前原生引擎直接使用截图中的文字、手牌和能量徽章位置，不再将截图统一缩放到固定分辨率。ADB 部署会托起卡牌并识别当前蓝色部署区域；无可靠蓝区时优先选择敌方目标，没有目标则使用战场中部兜底。macOS 实验通道仍使用友方结构锚点。上述方案尚未实现完整地形分割，也不区分治疗与伤害法术。

识别方案、样本对照、已验证功能与限制见 [原生迁移评估](native/MIGRATION.md)。

```shell
# 原生应用与 XCTest 使用完整 Xcode 工具链
DEVELOPER_DIR=/Applications/Xcode.app/Contents/Developer swift test --package-path native
# 复现能量与卡牌识别对照；结果逐行输出 JSON，不操作设备
native/.build/release/RumbleDiagnostics audit-tray static native/Evaluation/Frames/*.png
```

### macOS 安装包

```shell
./scripts/build_installer_macos.sh
open dist/魔兽大作战小助手.dmg
```

生成与应用一致的石板、黄铜边框安装盘，将“魔兽大作战小助手”拖到 Applications 即可安装。
应用使用深蓝满幅图标，避免系统添加白色底板；Applications 使用配套的黄铜文件夹图标。
安装盘中使用本地 Finder 替身指向 `/Applications`，只定制替身图标，不修改系统文件夹。
脚本使用 Swift 绘制安装背景、`dmgbuild 1.6.5` 写入 Finder 布局，最后校验镜像。
首次构建安装盘需要 Python 3 和网络，在忽略的 `build/dmg-tools` 内创建独立构建环境；
这些打包依赖不会进入 `.app` 或安装包，应用运行不需要 Python。
本地应用使用 ad-hoc 签名，未做 Developer ID 公证。

以下为旧版 NiceGUI 构建方式：

在项目根目录下运行以下命令编译构建:
```shell
brew install powershell/tap/powershell
pip install -r requirements.darwin.txt
pwsh ./py_to_exe.ps1
```
编译好的应用dmg安装包在当前目录下的warcraft_rumble_bot 0.0.0.dmg，打开拖动App图标到应用程序即可。

原生小助手模式已分离：**普通任务**（`pve`）只做普通任务；**弧光任务**（`arclight`）只处理弧光区域，当前区域 5/5 后停止，不转刷普通任务。可先打开目标弧光关卡再启动；地图入口有限搜索未找到时停止并提示。


### Agent SKILL

[魔兽大作战总入口](.agents/skills/warcraft-rumble/SKILL.md)共用棋子资料、固定主将顺序、阵容分享码工具和助手控制流程，按目标引用四个子技能：

- [暗月马戏团每日](.agents/skills/warcraft-rumble-darkmoon/SKILL.md)
- [布林顿的奖赏每日](.agents/skills/warcraft-rumble-blingtron/SKILL.md)
- [万圣节](.agents/skills/warcraft-rumble-halloween/SKILL.md)
- [弧光任务](.agents/skills/warcraft-rumble-arclight/SKILL.md)

支持项目技能发现的 agent 可直接读取仓库中的 `.agents/skills/`。安装到全局时，将上述五个同级目录一起复制到所用 agent 的技能目录（例如 `~/.agents/skills/` 或 `~/.codex/skills/`），保留相对引用和子目录。需要 Python 3 执行资料查询、分享码和只读日志脚本；原生小助手本身不依赖 Python。

活动的任务解析、换阵容、进度核验及领奖由 agent 按 SKILL 执行，战斗交给原生助手。助手没有通用每日任务解析、自动换队或结算自动暂停；agent 必须监控并及时接管，仍可能多开一局。各子技能附实机证据及验证范围，不能把历史每日要求当成当前任务。
