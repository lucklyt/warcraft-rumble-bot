# Agent CLI（首选运行方式）

在仓库根目录运行 `./rumble help`。首次会用 Swift 编译；构建日志在 stderr，正常命令 stdout 为带 `schemaVersion: 1` 和 `type` 的 JSON Lines。macOS 14+、Swift 工具链、已安装的安卓模拟器及 ADB 是前提；不需要安装或打开小助手 GUI。CLI 不下载模拟器、不处理账号登录。

```sh
./rumble doctor
./rumble open
./rumble observe --output /tmp/rumble/current.png
./rumble tap --x 300 --y 600
./rumble swipe --x 300 --y 800 --to-x 300 --to-y 400 --duration 350
./rumble back
./rumble run --mode pve --battles 1 --timeout 900
```

`doctor` 输出 ADB 路径、资源目录和设备清单。若未连接且本机已安装 BlueStacks，可执行 `open -a BlueStacks` 启动后重新检查，不需要用户先打开 GUI 小助手。游戏未登录时请用户完成登录；不要创建新账号或替用户接受协议。多个设备时必须指定 `--serial`。可用 `--adb /path/to/adb --serial device-id --port 5555` 覆盖默认 BlueStacks 路径；不会读取或覆盖 GUI 的配置。根目录 wrapper 自动定位 static；直接调用二进制时用 `--assets /repo/static`。

先观察并查看截图，OCR token 返回名字、置信度、矩形及中心点；坐标为原图像素，左上原点。不沿用前一页或滚动前的坐标。`observe --image /path/image.png --output /tmp/inspection.png` 可以离线检查截图，不连接设备。

## 执行一轮任务

1. 根据活动子 skill 打开挑战页，读当前原文和进度；配队规则、资料和分享码继续用共用 references/scripts。
2. 先选主将，再在游戏导入分享码并核验。CLI 不自动解析任务或配队；agent 通过 observe/tap/swipe/back 操作。分享码脚本仅生成数据，不代表已装备。
3. 进入正确模式或关卡后启动 `run`。模式：pve 普通任务，arclight 仅弧光，pvp 竞技，halloween 万圣节普通合作；不把普通任务当弧光。
4. 默认只观察到一场结算便返回，**在点击继续之前停止**。可用 `--wins N` 改为首次累计 N 胜，或显式 `--battles N`；同时设置时任一目标达到便停止。默认 900 秒超时，可设置至 86400。启动时已有结算先退出且不计数，避免重复统计上一局。计数从本次进程开始，不混入旧日志。弧光列表已完成也会返回。
5. 停止后 observe 读结算、回活动页核验真实计数和领取状态。胜场及部署指令日志不能证明特性任务完成。继续下一场前，根据进度决定配队或模式是否需调整。

在 agent 的终端后台会话启动长任务并保留进程 PID/会话句柄；发 SIGINT/SIGTERM 或终端 Ctrl-C 停止，等待退出后再接管。取消/超时退出码 130；错误 1；目标达成 0。stopped 的 objective_reached 仅表示引擎停止条件达到，活动完成仍须查看页面。没有独立 daemon 或跨进程 stop 命令。

CLI 与 GUI 共用默认数据目录的 native-engine.lock，运行时手动命令拒绝抢输入；不要用不同 --data-dir 绕开锁控制同一设备。默认目录 `~/Library/Application Support/WarcraftRumbleBot`，日志和结算诊断在其 log/、diagnostics/。当前 CLI 输入后端为 ADB，macOS 后台控制仍属于 GUI 的实验功能。

历史文档的“打开助手、选模式、点开始、监听结算后点结束”由上述 run 取代；其余任务语义、入口和配队规则保留。CLI 不自动关闭模拟器；仅在用户要求时用当前环境的应用控制能力关闭，并确认退出。
