# Omix AI Agent 系统（多前端 × 多后端分离架构）

Omix 的 AI 系统采用**前后端分离的多前端 × 多后端架构**，由 `cn.omix.util.ai.agent.AgentHub` 统一协调，任意前端与任意后端均可实时自由交叉组合（3 × 2 = 6 种完整可用组合），状态持久化在 `Omix/ai/agent-hub.json`：

- **三大前端（Frontend）**：
  1. **DeepSeek Harness Web UI** (`Harness`)：基于 CEF 的完整 WebUI（并内置右上角浮动前后端切换条 `plugin/agent-router/client.js`）。
  2. **Codex GUI** (`Codex`)：位于 `cn.omix.ui.agent.CodexAgentScreen`，1:1 原生还原 Codex 桌面界面（含花瓣 Logo、折叠侧栏、对话流与计划卡、Ultra 推理强度滑杆特效、账号/后端弹窗、用量卡与右侧检视器），完全接入 Agent 后端。
  3. **ZCode GUI** (`ZCode`)：位于 `cn.omix.ui.agent.ZCodeAgentScreen`，1:1 原生还原 ZCode 极客桌面界面（含黑底白 Z 徽标、几何渐变 Z 水印、项目树、橙色状态徽章、用量环与 4 枚快捷建议芯片），完全接入 Agent 后端。
- **两大后端（Backend）**：
  1. **DeepSeek Harness** (`Harness`)：独立 Node.js 进程运行 DeepSeek Harness 0.2.3-alpha.3，通过 `plugin/agent-router` 暴露受 bearer token 保护的 `/omix-agent/v1/*` HTTP + SSE 接口，允许 Codex/ZCode 原生界面免 CEF 直连驱动。
  2. **Codex Agent** (`Codex`)：位于 `cn.omix.util.ai.codex`，完整支持**双通道模型接入**（ChatGPT Codex OAuth Responses SSE 通道 + 通用 API 供应商通道 OpenAI Chat / OpenAI Responses / Anthropic Messages / Google Gemini，均使用 `SafeStorage` 加密存储凭证），以及完整本地开发工具（`list_files`、`read_file`、`write_file`、`edit_file`、`run_command`、`update_plan`、`grep_files`、`web_fetch`、`web_search`），并**彻底以 Omix 原生 Java 脚本系统（14 个 `script_*` 工具 + 动态 `custom_*` 工具 + 22 个 Minecraft 游戏工具）替代原版 Lua 脚本系统**。当用户在 DeepSeek Harness Web UI 中切换到 Codex 后端时，`plugin/agent-router` 通过 Java 桥接 `/v2/agent/codex/turns` 流式 NDJSON 接口把 Codex 回合原生投影进 Harness 对话流。
- **原生 Java LLM（游戏内轻量功能）**：`InGameTranslation`、`AutoL` 等仍由 `cn.omix.util.llm` 直接驱动，无需启动 Node.js，且支持一键将统一配置中的 API 供应商导入到 Codex Agent 的 API 通道（`.ai codex sync` 或 API 设置界面的「从统一配置导入」按钮）。

切换入口：`AIScreen` 模块的 `Frontend` / `Backend` 模式项、各前端内置的实时切换按钮，以及 `.ai frontend <harness|codex|zcode>`、`.ai backend <harness|codex>`、`.ai codex <status|import|logout|sync|api>` 指令。

## 运行与恢复

启动 AI 时自动创建当前 Minecraft 游戏根目录下的 `Workspace/`，与 `Omix/` 同级（使用客户端实际的 runDirectory，支持启动器版本隔离目录）。Omix 工作区插件将此目录注册到 Harness；游戏内与外部浏览器每次加载页面时默认选择它，不再要求手动指定文件夹。已有该工作区会话时保留当前会话，否则复用或创建该工作区的空白会话。页面加载后仍可手动切换其他工作区；已有文件、会话和其他工作区不被删除。

Harness 与音乐 WebUI 使用相同的居中圆角面板：常规窗口占画面宽度的 80%、高度的 82%，小窗口自适应为 92% × 90%，四周保留游戏背景并加暗。加载与失败提示也显示在面板内；调整游戏窗口大小时同步更新浏览器尺寸、位置与鼠标交互区域。

`.ai status` 显示状态，`.ai restart` 取消当前工作并重启服务；失败页面可按 R 重试。Esc 隐藏 AI 浏览器，任务仍可继续。游戏退出时终止 AI 进程及其子进程。AI、音乐和 ClickGUI 分别管理页面与服务，AI 故障不停止另外两个功能。

仅在 `home/profiles/omix` 不存在时使用上游 Web 模板初始化。后续启动、重试与升级直接加载已有 profile，保留模型设置、插件配置和会话；不要通过删除数据目录处理 `profile "omix" already exists`。此错误由旧启动脚本重复传入 `--from-default-profile` 引起，更新 JAR 并重启游戏即可使用修复后的脚本。

失败面板换行显示简短原因，最多显示 8 行；进程输出结束时将脱敏后的前 65,536 个字符保存到 `Omix/ai/harness.log`，供排查具体堆栈。诊断文本会对启动 token、API Key 和 bearer 凭据进行脱敏。

运行数据位于游戏目录的 `Omix/ai/home`；运行时按版本和平台解压至 `Omix/ai/runtime`。Node 24.23.0 继续复用 `Omix/music` 下的既有下载缓存，使用 SHA-256 校验；没有 Node 缓存时首次使用仍需要联网下载 Node。模型调用和联网工具按自身用途访问网络。

Harness 生产代码、Web 资源、pnpm 11.7.0 和所需原生依赖随 JAR 打包；不会在游戏启动时执行 npm install 或下载 Harness。JAR 内含 common.zip 和 Windows/macOS/Linux × x64/ARM64 的六份平台归档，每台电脑仅解压 common 与对应平台。Linux 使用与现有官方 Node 发行版一致的 glibc 环境。开发依赖、测试、源码映射、非目标架构，以及 Minecraft 客户端用不到的重型可选原生依赖（`@deepseek-ai/libreoffice-kit-*` 及其 `frame-forwarding/prebuilds`、`sherpa-onnx-*`、`@deepseek-ai/dsh-cua-macos` / `dsh-cua-windows`）在打包阶段裁剪且不拉取其远端 tarball；保留终端（`node-pty`）、会话持久化与系统锁（`koffi` / `node-addon-system`）、沙箱、图像处理（`sharp`）与搜索（`ripgrep`）需要的组件。`omix.patch.yml` 同步禁用默认挂载的 `office-kit` 与 `skill-office`（文档预览保留 Markdown/代码/HTML/PDF/文本），并由 `plugin/pruned-optional.mjs` 在插件管理器中隐藏并拦截对应的已裁剪可选 bundle，避免缺失原生组件时产生报错或警告。上游为开发预览版，更新必须重新锁定依赖并验证打包产物。

## 架构与协议

CEF 直接访问 Harness 独立的本机动态端口。启动 token 通过上游根页面交换为 HttpOnly cookie，日志不记录原始 token。AI 页面使用独立浏览器，不使用 ClickGUI 的路由、页面确认或关闭动画。

`.ai` 的浏览器链接采用同一认证流程：可见聊天文本只包含本机地址，完整认证 URL 放在链接点击事件中；命令不依赖 CEF 页面就绪，也不会自动打开浏览器。服务重启后重新执行 `.ai` 获取新链接。

`cn.omix.util.ai` 管理运行时、独立 Java HTTP 桥接、游戏工具及容器状态。`cn.omix.util.node` 管理共享 Node 下载与平台识别。Node 插件位于 `src-web/src-ai-harness/plugin/omix.mjs`，通过 Cordis 注册原有 22 个游戏工具及 14 个脚本开发工具和每步游戏上下文；详见 [AI Tools](ai-tools.md)。`plugin/workspace/` 是独立的 Host/Client 双端插件，使用上游 workspaceRegistry 注册目录、uiWorkspace 选择工作区，不修改 Harness 核心。游戏工具在 Minecraft 主线程执行，模型与网络请求在进程/工作线程中运行。

桥接仅监听 127.0.0.1，要求启动时生成的 bearer token、精确 Host，拒绝浏览器 Origin，不提供 CORS。Harness 凭据通过子进程环境传入；外部 MCP 通过游戏目录中权限受限的 Omix/development/bridge.json 发现实例。桥由 Client 独立管理，随客户端启动/关闭，重启 Harness 不终止外部会话。

| 接口 | 内容 |
| --- | --- |
| POST /v2/sessions | 建立独立 Agent 租约，返回 agentId 与 leaseMillis |
| POST /v2/agents/{id}/heartbeat | 续租（60 秒）；过期清理独占与调用占用 |
| GET /v2/snapshot | protocolVersion=2、instanceId、worldEpoch、tools、gameContext、toolContext |
| GET /v2/reference | 与 JAR 内模块、命令、工具参考一致的 text |
| POST /v2/calls | id、agentId、worldEpoch、name、arguments；返回 ok/value 或 ok=false/error |
| DELETE /v2/calls/{id} | 取消执行或为尚未到达的调用保留取消记录 |
| POST /v2/agents/{id}/release | 取消未完成调用、失效容器快照、释放游戏工具占用 |

调用 ID 不重复执行；最近 256 次之外的已完成结果可过期，但执行标识继续保留。每会话最多 2048 个调用、总计最多 16384 个；关闭会话清理记录和占用，v2 不依赖重启 Harness 释放配额。v1 路由保留兼容测试/旧插件，新插件统一使用 v2 租约。单次 HTTP 工具等待 30 秒；插件网络超时也会发送取消请求。多会话可使用通用能力，但同时只能一个 Agent 回合调用游戏工具。世界/玩家实例变化后拒绝旧 worldEpoch。

## 原生 Java LLM 与统一配置架构

游戏内轻量级 LLM 功能（`InGameTranslation`、`AutoL` Trigger AI 回复以及后续游戏内模块）由 `cn.omix.util.llm` 原生 Java 栈直接驱动，客户端启动即就绪，**不再依赖拉起 Node.js / DeepSeek Harness (`dsh`) 子进程**。

### 统一配置与 API Key 管理（Java + Harness 双向热同步）

`LlmConfigManager` 与 `LlmCredentialStore` 直接以 DeepSeek Harness 的标准目录 `Omix/ai/home` 为唯一事实来源，共享 `settings.yaml` 与 `.credentials.yaml`（version 1，POSIX 下强制 `0600` 仅属主读写），并采用与 `@deepseek-ai/dsh-atomic-write` 一致的 `<file>.lock` 跨进程排他锁和临时文件原子替换协议；`.credentials.yaml` 中 `refs` 下的所有 API Key 值在磁盘上均使用 `SafeStorage`（`HEAVY` 模式）加密保存，Harness 侧通过 `plugin/safe-credentials.mjs`（`omix-safe-credentials` 插件）在 `ctx.credentials.resolve` / `ctx.credentials.set` 层透明加解密，旧明文条目在加载时兼容读取并自动迁移加密：

- **命令统一配置**：通过 `.ai apikey [provider] <key>`、`.ai apikey clear [provider]`、`.ai provider ...`、`.ai model ...` 修改的 API Key、Provider、Base URL 与模型列表，会同时生效于原生 Java 游戏内模块与 DeepSeek Harness（已运行的 `dsh` 通过文件监听自动热加载，未启动的 `dsh` 在下次启动时直接读取）。
- **Web UI 反向同步**：在 DeepSeek Harness 的 Models 设置页编辑 Provider、模型或 API Key 时，原生 Java 层通过文件修改时间戳无锁检测变化并自动热更新目录与修订号。
- **凭据优先级**：与 `dsh-credentials-local` 完全一致——进程环境变量（只读优先） > `Omix/ai/home/.credentials.yaml`（可写） > `Omix/ai/home/.env`（只读兜底）。原始密钥绝不输出到聊天、日志或异常文本中。
- **多协议原生支持**：`NativeLlmClient` 基于 Java 21 `HttpClient` + 虚拟线程，禁止 HTTP 重定向以防凭据跨源泄露，支持 `openai-completions`（含 DeepSeek `chat-completions`）、`openai-responses`、`anthropic-messages`（含 DeepSeek `messages`）及 `google-generative-ai` 四种协议；针对 DeepSeek 官方路由在单次翻译/回复中自动关闭思考（`thinking: { type: "disabled" }`）以降低延迟。

### InGameTranslation 游戏内翻译

Render 分类的 `InGameTranslation` 默认关闭。通过 `.ai apikey`（或在 Harness Models 页面）配置好 Provider 与 API Key 后即可直接开启模块，**无需启动 Node.js / Harness**。在模块的 **Provider / Model** 中单独选择翻译模型；不会使用当前 AI 会话或默认模型兜底。模型目录直接从统一配置层加载并自动响应配置变更，模型 ID 区分大小写，已保存的选择在模型暂时不在列表时仍保留。更换 Provider 后需要重新选 Model。

Language 支持简中、繁中、英语、日语、韩语、俄语、德语、法语、西班牙语、葡萄牙语、意大利语、土耳其语、印尼语，默认简中；源语言自动识别。Chat、Scoreboard、Name Tags 分别控制启停及 `Translated` / `Bilingual` 显示。聊天默认原文下方显示译文，另外两项默认完全译文；界面双语使用同行 `原文 · 译文`，相同内容只显示一次。等待或失败时显示原文，模块后缀显示请选择模型、缺失 API Key（`No API key (.ai apikey)`）、就绪或重试状态；缺失配置和错误在进入世界时通过本地通知提示，同一次启用期间相同提示只显示一次。

聊天只处理启用后收到的玩家聊天和服务器系统消息，不翻译客户端自身提示。原始消息、签名、日志、聊天删除流程和 `getchatmessage` 继续使用原文，刷新译文只重建显示副本，保留当前消息滚动锚点。侧栏翻译在计算文本宽度之前完成，分数、排序、隐藏条目和 Sigma 偏移不变；名牌只改变原本可见的显示标签。玩家 ID、链接、命令片段、数字和时间在本地替换为占位符，模型不接收点击/悬停事件，译文恢复原样式和事件；好友、队伍和徽章识别继续用原始身份。已有 NameTags 显示的玩家/宠物主人 ID 同样保留。Tab 列表、物品说明、菜单、发送聊天与命令不在此模块范围内。

`cn.omix.util.translation` 提供文本模板、队列、缓存、显示控制及测试；`cn.omix.util.llm.GameLlmService` 负责原生 Java 单次翻译调用与严格输出校验：只接受匹配的条目 ID 与原始 `[[sN]]` / `[[/sN]]` / `[[pN]]` 标记序列，拒绝工具调用、截断、控制字符、`§`、非法 JSON 或缺失占位符。最多每批 16 项、8,000 字符，合并窗口 200ms，最多两个并发翻译请求、256 个等待项，单次请求超时 15 秒，全局游戏内 LLM 并发上限 4。故障退避从 2 秒增加至最多 60 秒；取消、换世界、换模型/语言或统一配置变更后旧结果不会回写。

聊天缓存只保存在本次运行内，换世界或关闭模块清除。记分板和名牌模板持久保存在游戏目录 `Omix/translation/ui-cache.json`；缓存按服务器、Provider/Model、目标语言、内容类别、模板及版本隔离，动态数字与被保护的玩家 ID 不写入模板。最多 5,000 项、10 MiB，30 天过期，后台原子写入；损坏或不兼容的缓存忽略重建。改变数字只替换本地占位符，无需再次调用模型。需要清除持久译文时先退出游戏，再删除该缓存文件。

### AutoL Trigger AI reply

在 AutoL 中选择 `Mode = Trigger`，再将 `Reply Mode` 设为 `AI`。通过 `.ai apikey`（或 Harness Models 页面）配置 Provider 与 API Key 后，在 AutoL 的 `AI Provider` 与 `AI Model` 中选定回复模型即可直接运行，**无需启动 Node.js / Harness**。目录从统一配置层实时同步，保存的 ID 区分大小写。模块后缀显示 `Select model`、`No API key (.ai apikey)`、`Replying`、`Ready` 或失败状态。

AI 回复使用现有 TriggerList 和玩家身份筛选。每次将发言者账号名及本条聊天正文作为数据，通过 `GameLlmService.chatReply` 原生 Java 异步调用所选模型，生成一句简短中文回应（支持 `Reduced` 与 `Aggressive` 两种提示风格）。`AI Cooldown (s)` 默认 5 秒，可设为 1–30 秒。全局最多一个待完成回复，生成中和冷却期间的新触发跳过。

回复发送前在 Minecraft 主线程检查模块模式、世界、玩家、连接、统一配置修订号及 `Only Cheaters`。开关模块、换世界或连接、切换 Provider/Model、回复方式或配置变更时取消待完成请求，旧结果失效。生成的正文继续应用 `NameInFront`、`SendL`、`Add /shout` 和 `<target>` 替换，并清理为最多 256 字符的单条聊天。失败状态通过模块后缀显示，新的有效触发可在冷却结束后重试。`Reply Mode = Text` 为默认值，使用原有 Word Pattern / Content 文案。

Trigger 判断、AI 请求生命周期及回复发送集中在 `AutoL.java` 中。Java 测试覆盖 `cn.omix.util.llm.*`（统一 YAML 配置与 0600 凭据存储、四协议原生 HTTP 客户端、翻译与聊天回复校验）、`cn.omix.util.translation.*` 以及 `AutoLTriggerTest`。

### PacketsLogger 管线

`AiPacketTools` 将 `configurepacketslogger`、`getpacketlogs`、`clearpacketlogs` 注册到现有 Java schema；Harness 插件通过 snapshot 自动发现，并沿用 POST /v2/calls 的鉴权、worldEpoch、调用去重、Agent 独占与主线程执行，不新增网络端口或工具传输协议。系统上下文提供工具使用说明，包正文仅在显式读取工具结果中返回，不自动注入每一步上下文。

捕获仍通过 PacketsLogger 的收发观察、方向过滤、名单和移动包精简；`PacketLogBuffer` 将所有采集记录写入 `PacketLogHistory`，会话历史不限条数，内存占用随记录数增长。Chat Output 可关闭，聊天排队/消费不影响 AI 历史。每条只保留有界文本快照，不把 Packet、世界或 ByteBuf 对象留在历史中；日志模块的会话身份使用弱引用，停止采集不会强持有旧世界。

历史读取是非消费式分页，游标包含独立会话标识与序号，可直接定位下一条记录。关闭模块保留历史，重启捕获、显式清空或世界/玩家/连接变化使历史和游标失效。模块关闭期间的会话变化在工具读取前复核。配置操作只应用通过完整校验的部分更新，立即发布过滤快照；工具回合结束保持用户模块设置，Agent 临时诊断需自行恢复本次更改。返回的包内容始终作为不可信游戏数据处理，不保证服务器已接受发送。

同一 Java schema、参数校验与后台编译服务同时提供给 Harness、Script Studio 和独立 stdio MCP。Node MCP 使用官方 SDK，离线文档可用，并自动发现已连接客户端的游戏工具；配置与 Agent 技能包见 [MCP 开发指南](script/mcp.md)。插件返回 canonical JSON value 或截图附件，供 Harness 工具卡片显示。安装其他插件应保持与锁定的 Harness 版本兼容。

运行时中的 `launch.mjs plugin <pnpm 参数>` 使用内置 pnpm 管理 `omix` profile。例如，以已缓存 Node 执行 `launch.mjs plugin add <插件包>`，并设置 `DSH_HOME` 为该游戏目录的 `Omix/ai/home`。安装插件需要网络时由 pnpm 访问网络；安装不改变内置 Harness 版本。Omix 核心插件由启动 overlay 挂载，用户插件保存在独立 profile 内。

## 构建和验收

Gradle 的 installAiHarness、bundleAiHarness、testAiHarness 接入构建流程。打包脚本以 package-lock.json 的 URL 和 integrity 获取其他目标平台的 optional dependencies，仅发生在构建时，并输出可复现 ZIP 与 SHA-256 manifest。无 Node 二进制的约束在 JAR 内容检查中覆盖所有 Harness 归档。

本地构建默认只打包 `common.zip` 和当前操作系统、CPU 架构的 AI 运行时包，例如 Windows x64 只包含 `windows-x64.zip`；其他平台的 optional dependencies 不会由打包脚本下载。此类 JAR 的 AI 功能仅适用于所选平台。GitHub 的构建、发布和 Harness 兼容性 CI 显式选择 `all`，继续包含 Windows、macOS、Linux 的 x64/arm64 共六个平台。

- 本地默认：`gradlew.bat build`（macOS/Linux 使用 `./gradlew build`）。
- 全平台分发包：`./gradlew build -PaiHarnessPlatform=all`。
- 指定单个平台：`./gradlew build -PaiHarnessPlatform=linux-arm64`；可选值为 `current`、`all`、`windows-x64`、`windows-arm64`、`macos-x64`、`macos-arm64`、`linux-x64`、`linux-arm64`。
- 直接调用 Python：`python src-web/src-ai-harness/scripts/bundle.py` 默认选择本机，`--platform all` 生成全部平台，也可指定上述单个平台。

平台选择计入 Gradle 增量构建输入；从全平台切回单平台时，会清除输出目录和待打包资源中遗留的其他平台归档，无需手动 `clean`。JAR 校验要求实际归档、manifest 与所选平台集合完全一致。

`node-pty` 仅打包按平台命名的 `prebuilds/` 原生文件，排除 npm 安装在 `build/` 中生成的本机产物（包括 Windows 的 ConPTY 副本），避免本机文件无法归属平台或覆盖其他架构。`testAiHarnessBundle` 随 Gradle `check` 执行，验证加入本机安装产物前后归档哈希一致、六个平台文件互不混入，并继续拒绝其他未归属平台的原生二进制。可单独运行 `python -B -m unittest discover -s src-web/src-ai-harness/tests -p "test_*.py"`。

使用 `node src-web/src-ai-harness/scripts/smoke.mjs <解压运行时路径>` 检查隔离 profile 首次启动、同一数据目录重启、用户覆盖配置保留、插件激活、Web 页面与认证；使用 `npm --prefix src-web/src-ai-harness test` 运行插件协议测试。Java 测试覆盖参数、容器快照、串行化、争用、世界切换、重复调用、取消、桥接鉴权和启动诊断脱敏。

跨平台归档完整性不能代替在目标系统实际运行；各系统的原生组件启动、CEF 中文输入、文件选择、缩放、流式输出、权限弹窗以及音乐/ClickGUI 回归需要对应环境验收。

自动化跨平台检查由 `.github/workflows/harness-runtime.yml` 提供：同一组归档在六种原生 runner 上分别解压，并运行 JSONL/SQLite 会话持久化、Koffi 原生 FFI、PTY 终端、图像处理和 Web 启动认证检查。运行器标签依据 [GitHub 官方文档](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)；新增工作流不代表已在这些平台执行成功。

### 本次实现的验收记录（2026-09-16）

- `gradle check` 通过：146 项 Java 测试、2 项插件测试（包含重复派发标识和运行中取消）、音乐服务测试、前端构建及 JAR 资源检查；另行执行的 4 项 WebUI 导航测试通过。
- macOS ARM64 从最终归档解压后，实际完成 Harness 启动、token/cookie 认证、未认证 API 拒绝、会话写入后重新打开、PTY 输出和图像处理检查。
- 独立浏览器实际显示首次引导、模型配置入口、工作区、设置和插件列表；Omix 插件显示为已启用。测试使用隔离 profile，没有使用真实模型密钥。
- 六平台 CI 尚未执行。开发游戏客户端已启动，但 CEF 依赖准备未完成，尚未验收游戏内中文输入、流式输出、工具卡片、权限弹窗、文件选择、缩放、Esc/隐藏恢复，以及 ClickGUI/音乐的游戏内交互回归。这些仍是发布验收项。

### 会话激活并发修复（2026-09-22，2026-12-02 适配 0.2.3-alpha.3）

锁定的 Harness 0.2.3-alpha.3 在 `ApiSessionAgentController` 中仍对命名会话创建／复用（`createSession` / `claims`）与历史读取触发的恢复（`resolve` / `resumes`）使用独立的去重表，两条路径并发时可能发生 `SessionAlreadyOwnedError`（`session/writer-held`）。Omix 的 `plugin/session-activation.mjs` 在 `sessionController.agents` 内按命名会话 ID 串行执行 `resolve` 与带 `sessionId` 的 `createSession` 激活，保留原来的工作区、预设和子代理校验；未指定 `sessionId` 的新建会话、不同会话以及已经开始的模型运行仍可并发。失败不堵塞后续重试，插件卸载时拒绝尚未开始的激活并恢复原方法。此适配器依赖锁定版本的内部接口，升级 Harness 必须运行 `session-activation.test.mjs` 并复核接口；不删除历史记录或绕过持久化写锁。

### 外部 MCP 游戏能力对齐

外部 MCP 与 Harness 共用 `MinecraftGameBridge` 和 `MinecraftCommandToolExecutor`，22 个游戏工具在 MCP 初始化时即可发现，另有 14 个脚本工具和 3 个连接／参考辅助工具。静态游戏 schema 由 Java 声明自动导出，连接后同步实时描述和参数并发出列表更新通知；`omix_status` 返回游戏内 AI 相同的上下文，`omix_reference` 返回相同文档。参见 [MCP 完整能力](script/mcp.md)。

脚本通过 `tools.register` 扩展 AI 能力，所有运行时 schema 由同一桥接快照提供。Harness 插件在启动、`agent/created`、`script_*` 工具调用完成后及每次 `system-prompt/assemble` 时从快照同步真实工具注册器，使后续步骤的 `ToolStep` 捕获与提示组装立即看到新增、替换或卸载的 `custom_*` 工具，同时保留 scope 过滤、排序和 PTC 呈现；MCP 在加载任务轮询和后台发现中同步工具列表。回调执行在客户端线程，绑定脚本代次；参见 [自定义工具](script/custom-tools.md)。
