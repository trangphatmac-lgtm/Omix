<div align="center">

<h1>Omix Client</h1>

<p><strong>An AI-native Minecraft hacked client with Java scripting and MCP support.</strong></p>
<p>Minecraft 1.21.11 · Fabric · Java 21</p>

<p>
  <a href="#快速开始">快速开始</a> ·
  <a href="#界面与模块">界面与模块</a> ·
  <a href="#ai-agent">AI Agent</a> ·
  <a href="#java-脚本与-mcp">脚本与 MCP</a> ·
  <a href="#从源码构建">从源码构建</a> ·
  <a href="docs/README.md">使用文档</a>
</p>

</div>

Omix 基于 DSJ 的 Remix 开发，集成了战斗、移动、背包管理和世界交互等模块。你可以在 ClickGUI 中调整模块和 HUD，也可以让游戏内的 AI 查看背包、检查配置，或编写能直接加载的 Java 脚本。外部 Agent 也能通过 MCP 使用同一套游戏工具和脚本接口。

## 快速开始

1. 创建 **Minecraft 1.21.11** 实例，选择 **Java 21**，安装 **Fabric Loader 0.19.3** 或更高版本。
2. 将 **Fabric API**（本项目使用 `0.141.4+1.21.11`）和 **Omix JAR** 放进该实例的 `mods/` 目录。如果你下载的是源码，请先[构建 JAR](#从源码构建)。
3. 启动游戏并进入世界，按 <kbd>Right Shift</kbd> 打开 ClickGUI。

下表中的按键为默认绑定。以 `.` 开头的命令在游戏聊天框中输入。

| 想做什么 | 操作 |
| --- | --- |
| 打开模块面板 | <kbd>Right Shift</kbd> |
| 打开 AI 面板 | <kbd>.</kbd>（句点键）或输入 `.ai` |
| 在浏览器中配置模块 | 输入 `.webpanel`，点击聊天中的本地链接 |
| 打开脚本工作台 | `.script` 或 ClickGUI → Render → Scripts |
| 打开音乐播放器 | ClickGUI → Render → MusicPlayer |
| 查看命令、模块和按键绑定 | `.help`、`.modules`、`.bind list` |

## 界面与模块

<div align="center">

<a href="docs/modules/combat.md">Combat</a> ·
<a href="docs/modules/exploits.md">Exploits</a> ·
<a href="docs/modules/move.md">Move</a> ·
<a href="docs/modules/player.md">Player</a> ·
<a href="docs/modules/render.md">Render</a> ·
<a href="docs/modules/world.md">World</a>

</div>

### 自定义界面

ClickGUI 默认使用 **Panel**。在 `Render → ClickGui → Mode` 中还可以选择 Remix、Sigma、[Skeet](docs/skeet-clickgui.md)、[Setsuna](docs/setsuna-clickgui.md)、[Opai 或 Neverlose](docs/opai-neverlose.md)。HUD 可独立切换 Classic、Omix、Sigma 和 Opai 四种样式。

例如，想保留默认面板，搭配 Opai HUD 并保存为一套配置，可以依次输入以下命令。

```text
.clickgui mode Panel
.hud mode Opai
.cfg save daily
```

之后用 `.cfg load daily` 恢复，或用 `.cfg folder` 打开配置目录。更多用法见[命令参考](docs/commands.md)。

### 音乐与歌词

内置的 **Tritium Music** 支持搜索歌曲、浏览歌单和查看歌词。在 `MusicPlayer → Screen Mode` 中选择居中面板（Half Screen）或全屏（Fullscreen）。

- **HUD** 上的曲目信息、歌词、频谱和切歌提示可通过 `MusicInfo`、`MusicLyrics`、`MusicSpectrum` 和 `MusicToast` 分别开关。
- **世界歌词**（`WorldLyrics`）让歌词出现在玩家周围。可选择单行或多行，调整显示距离、方块遮挡、发光和节拍动画。

### 账号与代理

从主菜单的 [Account Manager](docs/account-manager.md) 添加或切换账号。进入 `Proxy` 可配置 SOCKS5 代理，也可以管理 FisProxy 会话。输入 `.fis help` 查看相关命令。

## AI Agent

按 <kbd>.</kbd> 打开默认的 **Harness** 界面，在「设置 → 模型」中配置提供商和 API Key，选好模型后就可以开始对话。首次使用 DeepSeek Harness 时，客户端会按需下载 Node.js。

进入世界后，可以先试试这条只读取背包的请求。

> 帮我统计背包和快捷栏里一共有多少根火把，列出它们所在的槽位，不要移动物品。

### 切换界面和后端

在 `Render → AIScreen` 中，`Frontend` 决定你看到的界面，`Backend` 决定由哪个 Agent 执行任务。两项可以独立选择，默认都为 Harness。

| 设置 | 可选项 | 命令示例 |
| --- | --- | --- |
| 游戏内界面 | Harness、Codex、ZCode | `.ai open zcode` |
| 执行后端 | DeepSeek Harness、Codex Agent | `.ai backend codex` |

切换到 Codex Agent 后，可用 `.ai codex api` 打开 API 设置，或用 `.ai codex sync` 导入已配置的提供商。输入 `.ai status` 查看当前组合和服务状态。

**游戏内翻译**也能使用已配置的模型。在 `Render → Translation` 选择提供商、模型和目标语言，即可为聊天、计分板和玩家名牌分别设置译文或双语显示。翻译由客户端直接调用模型，无需打开 Agent 面板。

## Java 脚本与 MCP

### 加载第一个脚本

输入 `.script` 打开工作台，从 [Sprint 模板](docs/script/examples/Sprint.java) 创建脚本。也可以在聊天框逐条执行以下命令，等待检查通过后再加载。

```text
.script create MySprint Sprint
.script check MySprint
.script load MySprint
```

加载后，在 **ClickGUI → Move** 中启用 **Script Sprint**。向前移动且未潜行时，脚本会让玩家自动疾跑。

源码保存在当前实例的 `Omix/scripts/MySprint.java`。修改后用 `.script reload MySprint` 重载，或用 `.script unload MySprint` 卸载并保留源码。脚本会在客户端内执行，请只加载你信任的代码。

### 接入外部 Agent

1. 在游戏中输入 `.script mcp`，等待客户端准备好 Node.js 和 MCP 配置。
2. 打开当前实例的 `Omix/scripts/.agent/mcp-config.json`，将其中的 `omix` 服务配置添加到支持 stdio MCP 的客户端。
3. 连接后调用 `omix_status` 确认实例状态。游戏运行时可读取游戏状态、操作容器或调试脚本。关闭游戏后仍可查阅脚本 API 和模板。

## 从源码构建

准备 **JDK 21** 和 **Python 3**（CI 使用 3.12）。仓库自带 Gradle Wrapper，首次构建会联网下载 Gradle、Node.js 和项目依赖。

| 任务 | macOS / Linux | Windows PowerShell |
| --- | --- | --- |
| 启动开发客户端 | `./gradlew runClient` | `.\gradlew.bat runClient` |
| 构建并检查 | `./gradlew build` | `.\gradlew.bat build` |
| 打包全部平台的 Harness 运行时 | `./gradlew build -PaiHarnessPlatform=all` | `.\gradlew.bat build -PaiHarnessPlatform=all` |

构建产物位于 `build/libs/`。安装时选择 `omix-<版本>.jar`，跳过以 `-sources.jar` 结尾的源码包。默认构建只包含本机系统和架构的 Harness 运行时。跨平台分发时使用上表最后一条命令，覆盖 Windows、macOS 和 Linux 的 x64 与 ARM64 架构。

## 参考文档

<div align="center">

<p>
  <a href="docs/README.md">模块与配置</a> ·
  <a href="docs/commands.md">命令参考</a> ·
  <a href="docs/ai-tools.md">游戏工具</a> ·
  <a href="docs/script/README.md">脚本开发</a> ·
  <a href="docs/script/examples">示例脚本</a> ·
  <a href="docs/script/custom-tools.md">自定义 AI 工具</a> ·
  <a href="docs/script/mcp.md">MCP 指南</a>
</p>

<p>欢迎通过 Issue 反馈问题或提出建议，也欢迎提交 Pull Request。</p>

<p>
  <a href="LICENSE">MIT License</a> ·
  <a href="THIRD_PARTY_NOTICES.md">第三方组件与许可声明</a>
</p>

</div>
