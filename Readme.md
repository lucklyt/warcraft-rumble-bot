# 魔兽大作战：Agent Skill + Swift CLI

把这个仓库交给 AI 助手，然后告诉它：

> 阅读仓库 AGENTS.md，帮我完成布林顿每日任务，再做弧光任务。

Agent 负责读取当前任务、选主将和阵容、操作游戏、核验进度与领奖。CLI 负责截图、OCR、ADB 输入和战斗运行。**不需要安装或打开图形小助手，也不需要把 skill 安装到全局。** 仓库入口是 [AGENTS.md](AGENTS.md)，活动知识在 [.agents/skills/warcraft-rumble](.agents/skills/warcraft-rumble/SKILL.md)。

## 环境准备

- macOS 14 或更高版本，Swift 5.9+ 工具链（Xcode 或 Command Line Tools）。
- 已安装的安卓模拟器，游戏已安装并登录，ADB 可连接。当前默认是 BlueStacks 的 hd-adb。
- 能读取图片、执行终端命令的 AI 助手。模型理解任务；CLI 本身不包含大模型，不会仅凭自然语言自动换队。

```sh
git clone https://github.com/lucklyt/warcraft-rumble-bot.git
cd warcraft-rumble-bot
./rumble help
./rumble doctor
```

`./rumble` 自动编译 Swift CLI，后续使用增量构建。构建日志输出到 stderr，命令结果输出为 JSON Lines。无需 Python 战斗引擎；本地卡牌查询及分享码脚本使用 Python 3 标准库。

其他 ADB/设备可显式指定：

```sh
./rumble doctor --adb /path/to/adb
./rumble observe --adb /path/to/adb --serial emulator-5554 --output /tmp/rumble.png
```

模拟器安装、游戏登录仍由用户准备；项目不会自动下载游戏或登录账号。

## Agent 工作方式

1. 读取总 skill，按目标选择布林顿、暗月马戏团、万圣节或弧光子 skill。
2. 截图读当日真实要求，合并可同时完成的条件。
3. 先选主将，再导入阵容。无明确阵容限制时使用用户指定的萨尔强力阵容。
4. 运行一场，停在结算页；返回活动核验计数，决定下一场。
5. 完成后领取已赚取的任务奖励，保留当前阵容。购买、升级及消费活动货币需要用户授权。

详细 CLI 契约见 [CLI 操作说明](.agents/skills/warcraft-rumble/references/cli.md)。历史 GUI 操作说明以该文档为优先。

```sh
./rumble open
./rumble observe --output /tmp/rumble/current.png
./rumble tap --x 300 --y 600
./rumble swipe --x 300 --y 800 --to-x 300 --to-y 400 --duration 350
./rumble back
./rumble run --mode pve --battles 1 --timeout 900
```

截图和 OCR 坐标保持原始像素，左上角为原点，不需要固定模拟器分辨率。每次换页或滚动后重新观察，不照抄示例坐标。

模式：`pve` 普通任务、`arclight` 仅弧光、`pvp` 竞技、`halloween` 万圣节普通合作、`winter` 冬幕节普通难度合作；另保留 `arthas` 既有引擎模式。活动每日要求由 agent 解读，不能把模式运行成功等同于任务完成。

## 有界运行与停止

`run` 默认一场结算、900 秒上限，达到目标后在点击“继续”之前返回。支持 `--battles N` 或 `--wins N`，两者同时给出时任一满足便停止。弧光关卡列表显示完成时也会停止。启动时已有的结算页先退出、不计入本轮，避免重复计算同一局。统计只属于当前进程，任务进度以游戏活动页为准。

Agent 应保留终端会话或启动进程 PID，用 Ctrl-C、SIGINT 或 SIGTERM 停止，并等待退出后再操作。退出码：成功 0，错误 1，取消/超时 130。输出包括 started、status、statistics、log、perception、stopped、error，均带 schemaVersion=1。没有后台 daemon，也没有自动关闭模拟器的隐式行为。

CLI 不读取或修改 GUI 配置。默认使用 `~/Library/Application Support/WarcraftRumbleBot` 存放日志、诊断截图及共用引擎锁；GUI 和 CLI 不可同时控制。`--data-dir` 可指定存储目录，但不要以此绕开设备互斥。

## 阵容与任务知识

- [主将固定排列](.agents/skills/warcraft-rumble/references/leader-navigation.md)
- [分享码生成、导入和默认阵容](.agents/skills/warcraft-rumble/references/deck-sharing.md)
- [任务解析和完成核验](.agents/skills/warcraft-rumble/references/task-workflow.md)
- [棋子资料与 PvE 排名](.agents/skills/warcraft-rumble/references/catalog.md)

Agent 使用这些资料做决策，CLI 当前不自动执行分享码导入或单局特定棋子的成功部署计数。原生战斗复用严格槽位轮换、当前槽等待能量、拖起后识别部署区域及无蓝框时选择敌方目标的逻辑。

## 开发与可选界面

```sh
swift test --package-path native -c release
python3 scripts/test_cli.py
./rumble observe --image native/Tests/Fixtures/arclight-map.png --output /tmp/offline.png
bash scripts/build_native_macos.sh
```

`native/Core` 是共用 Swift 引擎，`native/CLI` 是 agent 接口，`native/Sources` 是可选 SwiftUI 界面，`static` 是引擎的模板与模型资源。图形应用与安装包构建脚本继续保留；旧 Python FSM 自动化代码已移除，战斗逻辑统一在 RumbleCore。

新增活动优先扩展子 skill，稳定且高频的机械操作再沉淀为 CLI 能力。不要把每日任务文本或账号状态写死进战斗引擎。
