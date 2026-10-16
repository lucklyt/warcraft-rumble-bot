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

需要 macOS 14+、Swift 工具链，以及运行中的 Android 模拟器和 ADB。
默认使用 BlueStacks 自带的 `/Applications/BlueStacks.app/Contents/MacOS/hd-adb`；
其他模拟器可在应用“设置…”（⌘,）中选择 Android platform-tools 的 `adb`。
只有一个在线设备时自动选择；多个设备时必须填写序列号。
配置、日志和诊断截图保存在 `~/Library/Application Support/WarcraftRumbleBot/`。
首次启动可读取旧 YAML 的游戏模式、端口和定时时间；之后独立保存为 `native-config.json`。

⌘R 启动，⌘. 停止；开始任务时自动保存配置。关闭主窗口后可通过菜单栏图标管理任务。
输入与截图通过设备内部的 ADB 完成，不移动 Mac 鼠标或切换 Mac 窗口焦点。
应用不内嵌 ADB；使用 ad-hoc 签名，未做 Developer ID 公证。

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
