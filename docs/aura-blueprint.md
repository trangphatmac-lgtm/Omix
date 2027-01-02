# Aura 旋转蓝图

打开 **Combat → Aura → Rotation Mode**。默认的 `Simple` 沿用原有的选敌、转速、平滑和移动修正。选择 `Advance` 会打开独立的 ImGui 界面。Panel 下次可点 **Open editor**。下拉菜单也能再次选择 `Advance`，Remix 和 Setsuna 在 `Advance` 上右键即可重开。加载配置与脚本赋值不会弹出编辑器。

## 第一次编辑

1. 选择 **Presets → Starter**，或直接编辑已有蓝图。默认链路为 `Aura Tick → Target Priority → Best Hit Vec → Acceleration → Hybrid → GCD Fix → Rotation Output`。
2. 选中 `Target Priority`，将 `Priority` 改成 `Health`。也可以把底部 **Target** 中的 `Score Expression` 拖到该节点上，输入自己的公式。
3. 选中 `Acceleration`，用 **Node type** 切换到 `Linear` 或 `Sigmoid`。菜单只列出能保留现有连线的同阶段节点。每个区间的左、右数值分别为下限和上限，两端相等时取固定值。
4. 选中 `Rotation Output` 调整 `Silent`。默认开启时相机可以自由移动，关闭后相机跟随输出角度。还可以选择只控制一个轴、连续偏航和移动修正。
5. 点 **Apply** 或按 **Ctrl+S**。关闭编辑器后 Aura 恢复工作。可以独立编辑蓝图，无需先启用 Aura。

编辑时会暂停 Aura 的攻击和旋转。保存会把当前设置和已应用的蓝图写入 Omix 的 `Default` 配置。使用命名配置时，可在配置管理界面另行保存。切回 `Simple` 会保留已应用的蓝图和原有参数。旧版 Aura 配置缺少旋转模式时默认使用 `Simple`，缺少蓝图时初始化为 `Starter`。

## 在节点上编辑

新蓝图和未指定视图的旧蓝图默认开启 **Inline**，每张卡片直接显示自己的参数。拖动标题栏可以移动节点，拖动数值可以调整参数。缩得很小时画布会显示概览，点卡片的控件区或双击标题即可放大编辑。点顶栏 **Inline** 或按 **Ctrl+I** 可以切换到右侧详情栏。已保存的视图偏好会保留，两种视图共用节点坐标。

底部 **Parts** 提供可以接线的配置节点。点击主节点左侧带加号的设置引脚，或在侧栏 **Inputs** 中点击空位，可以直接选择兼容部件。搜索框也能按部件名称、所属模式或参数名称搜索，例如 `Noise3 Radius`。断开可选部件后，主节点使用相应的默认值。配置在编译蓝图时组合，采样状态由各求解器独立维护。

## 一键自动布局

点顶栏 **Auto layout** 或按 **Ctrl+L**。编辑器会按连线从左到右分列，尽量对齐相连的引脚，并沿卡片之间的空隙引导跨列连线。独立的实验分支和未接线的节点会分组放置。布局完成后会自动显示全图。若只想把画布缩放到全图，按 **F** 即可保留原位置。

布局只改节点坐标，参数、连线和当前选择都会保留。按 **Ctrl+Z** 可一次撤销整次布局，按 **Ctrl+Y** 重做。点 **Apply** 或按 **Ctrl+S** 保存。部分多路分支仍可能出现交叉，把鼠标移到连线上即可高亮整条路径。

## 画布操作

| 操作 | 结果 |
| --- | --- |
| 单击底部卡片，或拖到画布 | 添加新节点。搜索框跨分类搜索，卡片过多时用滚轮或翻页箭头浏览 |
| 拖卡片到兼容的节点或数据线 | 原位替换或插入新节点。插入处空间不足时自动移动同排后续节点 |
| Ctrl+I | 在画布内编辑与右侧 Details 之间切换 |
| Ctrl+L | 按连线从左到右自动布局并显示全图 |
| 右键点节点 | 聚焦、重置设置、替换、复制或删除 |
| 左键拖节点标题，按住 Shift 拖动 | 移动节点，按住 Shift 时吸附网格 |
| 拖空白处、按住中键或右键拖动画布 | 平移。滚轮以指针为中心缩放 |
| 双击节点、按 F | 聚焦节点，或让全部节点适应窗口 |
| 拖动任一引脚，松到另一端 | 连接输入和输出。同一个输出可分给多条支路，每个输入最多接一条线 |
| 右键点线或引脚 | 断开这条线。右键输出引脚会断开它的所有下游连接 |
| 右侧 Details | 编辑参数，重置本节点，复制或删除节点。点 Inputs 下的来源可跳到上游 |
| Ctrl+单击数值 | 精确输入。区间可分别编辑两个数值 |
| Ctrl+F、Ctrl+D、Delete | 搜索、复制选中节点、删除选中节点。起点和输出不可删除 |
| Ctrl+Z、Ctrl+Y、Ctrl+Shift+Z | 撤销或重做，包括替换节点和载入预设 |
| Ctrl+P | 打开或关闭当前草稿的模拟预览 |
| Esc | 取消连线、关闭弹窗或退出编辑器。有未应用的改动时可以继续编辑、放弃或应用 |

### 调试旋转轨迹

点顶栏 **Preview** 或按 **Ctrl+P**。曲线在侧栏或 Inline 视图的右下角显示最近 3 秒的模拟结果，金色是目标点对应的角度，紫色是最终输出角度。点 **Yaw**、**Pitch** 或曲线区域切换坐标轴。画布上未触发的支路线条会变暗。参数、连线或预设改变时预览会重新开始，点右上角的重置图标也能从头播放。

- **1 target** 适合比较同一目标横移时不同路径的响应。把 Acceleration 换成 Sigmoid，观察转向起步和转向结束时两条曲线的距离。
- **2 targets** 模拟两个距离交替变化的目标。A 有 20 点生命和 4 点护甲，B 有 7 点生命和 12 点护甲。将 Distance 改成 Health，可以看到图例中的目标变化。加载 Branch 预设还能看到蓄力变化时交替点亮的两条路径。
- 预览以每秒 20 tick 模拟无遮挡场景，攻击距离为 3 格，鼠标灵敏度为 50%，蓄力每秒重置。没有有效输出时曲线留空。模拟使用独立的草稿副本，不会获取或操作真实实体、改变玩家视角或修改已保存的蓝图。

### 引脚和运行规则

- 蓝图按数据依赖运行。版本 1 的蓝图会自动升级，去掉重复的普通执行线，将原来由分支控制的节点转为条件输入。版本 1 和 2 的旧配置会自动展开改动过的设置和噪声层，保留未改动项的原始默认值。下次保存时写入版本 3。
- 从绿色数值输出拖线时，参与每 tick 运算的节点会显示可选的 `If` 输入。接入后，数值达到 0.5 时运行该节点，低于 0.5 或来源没有值时跳过。断开时始终启用。`Branch` 将输入与 `Threshold` 比较，达到阈值时 `True` 输出 1、`False` 输出 0，未达到时相反。两者也可以接到 `Weight`。
- 圆形引脚传输数据。蓝色为候选列表，青色为实体，黄色为世界坐标，紫色为旋转，绿色为数值。空心表示未连接。路径的 `Goal` 可接点或角度。跨阶段节点的 `Subject` 可接实体、点或角度。
- 只有最终连到 `Rotation Output` 的依赖会参与计算。每个节点每 tick 最多运行一次，多个下游可共享结果。可以在画布上保留尚未接入的试验分支。一张蓝图最多保存 2,048 个节点。删除串联部件的中间节点时，会把前一节点接回原有下游。
- 连线会检查方向、类型和环路。缺少必填输入或评分表达式无效时，点红色提示可定位问题。无效草稿不能覆盖已应用的蓝图。
- 旋转始终携带目标身份。没有有效输出时，当次不攻击、不提交旋转。切换目标时，普通路径重新起步，带速度历史的求解器按各自规则衔接。分支中断会重置该分支的运行状态。切换世界、切换模式或关闭模块会清理历史。
- Aura 的 `Rotation Range`、Targets、Teams、AntiBot 等仍决定候选范围。攻击继续遵守原有距离、穿墙距离、武器、冷却、射线检测与模块优先级。高级路径自行控制速度，最终按优先级 400 提交给 RotationManager。

## 预设与混合

| 预设 | 用途 |
| --- | --- |
| Starter | 距离优先、近点瞄准、加速度、Hybrid、GCD 修正 |
| Mixture | 同一个瞄准点分别送入 Sigmoid 和 Acceleration。Target Weight 将距离映射成两者的混合权重 |
| Noise3 / Layers | 两个独立的 Noise Layer 以 2∶1 的权重调制 Mouse Speed 的 Aim speed |
| Prediction / Noise3 | 当前与预测的水平、垂直四组各启用一种选点方式，前瞻 1–2 tick。适合观察多个来源的权重和轨迹 |
| Bezier / Noise2 | Best Hit Vec、Smart Aim、Noise2、GCD Fix。可直接对照调整反应延迟、预测和贝塞尔参数 |
| Scoring | 使用自定义评分、Nearest Hit Vec、Sigmoid 和 Circle |
| Branch | 把蓄力接入 Branch，两个数值输出分别接入 Sigmoid 和 Acceleration 的 If。Mixture 接收当次有效的路径 |

**三个层级均可混合。** `Rank Mixture` 按实体合并两组归一化排名。`Point Mixture` 在同一目标上插值，也可以单独指定高度权重。`Mixture` 按最短偏航弧混合旋转，支持 Weighted、Per axis、Closest 和 Alternate。两路指向不同目标时选择一路完整结果，避免转向与攻击对象不一致。

`Weight B` 为 0 时取 A，为 1 时取 B。连接可选的 `Weight` 数值引脚会覆盖手动权重。可用 `Target Weight` 按目标指标控制，用 `Oscillator` 周期切换，也可以直接接 `Aura Tick` 的 `Charge`。数值节点还提供反向输出 `1 - x`。需要混合三路时，先混合 A 和 B，再将结果与 C 混合。若三路等权，两次 B 权重分别用 0.5 和约 0.33。

## 评分表达式

`Score Expression` 会给每个候选单独评分。默认分数越小越优先，打开 `Higher wins` 可反向排序。分数相同时沿用输入顺序。非有限结果会淘汰该候选。表达式最多 512 个字符，变量名忽略大小写。

```text
distance + (health + absorption) * 0.2 + fov / 90 - current * 0.5
```

这个例子综合距离、有效生命值和视角偏差，给上一 tick 选中的目标减去 0.5 分，减少频繁切换。若只想在可见目标中选择，可以先接 `Target Filter` 并打开 `Visible only`。也可以把不可见目标放到备选位置。

```text
visible ? distance + health * 0.2 : 100 + distance
```

| 变量 | 含义 |
| --- | --- |
| distance | 眼睛到目标碰撞箱最近点的距离，单位为方块 |
| health、absorption、armor | 生命值、吸收值、护甲值 |
| fov | 相机朝向与指向目标碰撞箱中心的角度差，单位为度 |
| livingTime 或 age、hurtTime | 实体已存活的 tick 数和受伤计时 |
| speed | 每 tick 的位移长度 |
| current、visible | 上一次是否选中该实体、眼睛到目标头部是否无遮挡。成立为 1，否则为 0 |
| charge、pi | 攻击蓄力进度和圆周率 |

支持括号、`+ - * / % ^`、比较、`&& || !` 和 `条件 ? 真值 : 假值`。函数包括 `abs`、`sqrt`、`log`、`sin`、`cos`、`min`、`max`、`pow`、`clamp(x, low, high)`、`if(test, yes, no)`。三角函数使用弧度。解析器仅计算这些数值表达式，不能执行脚本。

## 节点参考

**Target Selection** 支持串联过滤、排序和锁定。Target Priority 可按 Distance、Health、Fov、LivingTime、Armor 排序，也支持 ShortAim、ShortAimSwitch、Ultimate 和 Single。Health 包含吸收值，LivingTime 默认优先存活更久的实体。Target Lock 提供 Hold、Switch 和 Single，可设置延迟与换目标所需的分差。

**Aim Point Selection** 提供 Best Hit Vec、Nearest Hit Vec、Head、Box Point、Random Point、Circle Point、Future Pitch 和 Range Based。Smart Aim、Point Pattern、Prediction 可继续处理已有的点。Prediction 能分别调节自身和目标的提前量、垂直比例与最大偏移。

**Aim Path** 提供 Linear、Acceleration、Sigmoid、Interpolation、Bezier 和 Direct。Acceleration 可接 Path Response 来配置在目标上的缩放、距离偏置和误差。路径节点的 Rotation 输出为处理后的角度，Raw 输出为对应瞄准点的原始角度。可将前一个路径的 Rotation 接到后一个路径的 Goal。

## 14 种 Randomize 模式

底部 **Noise** 包含 OpenAugustus-Plus KillAura 的 14 个选项。每一个都是独立节点，可以在同一张图里重复使用。Noise、Turbo、Noise2、Noise3 和 AI 的 `Subject` 可接实体、点或旋转，同时输出角度和点。其他节点接收并输出旋转。

| 节点 | 处理方式 |
| --- | --- |
| None | 原样传递角度 |
| Basic | 两轴独立采样，支持 SecureRandom、Random、Gaussian 和 Intave |
| Doubled | 每轴分别插值两组随机偏移并相加 |
| OnlyRotation | 依据上游路径的速度上限判断是否加扰动。没有上限时使用 Fallback limit |
| Hybrid | 已命中时逐步收缩偏移，最多尝试 9 次射线检测 |
| PolarTest | 默认在 20 度圆盘中生成 1,000 个候选，按步幅和 3 格射线结果选择 |
| Circle | 以 0.2–0.7 弧度推进相位。区分命中与脱靶半径，逐步收缩直到连续命中 |
| Advanced | 默认 1,000 个候选，依次检查步幅、转角、偏移变化、使用次数和命中。可直接配置 Smart rotate、Reduced rotate。Step Limits、Angle Changes 和 Pitch Outliers 分别控制步幅、角度变化和俯仰离群 |
| Noise | 三次子步、速度历史、动态贝塞尔目标、未来俯仰范围、逐轴制动及两种抖动 |
| Turbo | 从双方历史估算提前量，根据预计范围保持偏航，控制加速度和轴扰动 |
| Noise2 | 根据两侧边界的运动趋势预测可瞄准区间，生成并自适应调整贝塞尔曲线 |
| Noise3 | 独立预测、组合当前和未来选点，求解两轴鼠标运动，分别维护理想与实际角度 |
| LegitTest | 使用相机当前角度 |
| AI | 占位模型。没有加载训练权重，使用确定性插值和转角上限 |

### Noise2

从 **Presets → Bezier / Noise2** 开始。主节点直接控制瞄准速度、前段减速和后段减速，每 tick 推进三个鼠标子步。其余配置按需接入。区间两端可独立编辑，旧蓝图中的单个数值会读成上下限相同的固定值。

| 输入 | 部件 | 调节内容 |
| --- | --- | --- |
| Prediction | Prediction Window | 反应时间、前瞻、Attention 采样窗口、预测误差和误差平滑 |
| Correction | Super Correction | 方向变化时的修正概率、修正延时和额外精度 |
| Curve | Curve Shape | 额外误差、正交偏移比例和上限、重复终点控制点、曲线自适应 |
| Aim point | Point Tracking | 瞄准点角度差、BestVec 俯仰混合、跟随比例和两轴的超距保持 |
| Offsets | Noise2 Offset | 两轴偏移区间及各自的噪声推进速度 |
| Recording | Mouse Recording | 开启 Recorded mouse jitter 后，用 Paste pattern 导入剪贴板中的 Augustus ClickPattern JSON。可单独清除录制 |

例如，复制下面的 JSON 后点 **Paste pattern**。每个数组元素依次为偏航、俯仰增量。录制只作用于旋转，每 tick 读取一组。`Delays` 按按下、松开成对读取，单位毫秒。读完这些延时后从头循环，若角度样本先用完则保持最后一组。`TimeMillis` 用实际时间，`Ticks` 和预览按每 tick 50 毫秒推进。`Multiplier` 调节播放倍率，未指向实体时叠加 `Air multiplier`。省略延时则按角度样本循环。没有录制时跳过这一项。Omix 的攻击节奏仍由 Aura 管理。

```json
{"Delays":[100,50],"Rotations":[[0.15,-0.15],[0,0.15],[-0.15,0]]}
```

### Noise3

**从两层噪声开始。** 载入 **Presets → Noise3 / Layers**，按 **Ctrl+L** 整理连线。两张粉色的 `Noise Layer` 卡分别生成 Sinus 和 Noise。把它们的 `Weight` 设为 2 和 1，两层在 `Aim speed` 中的占比就分别为 66.67% 和 33.33%。要调整速度变化幅度，编辑 `Mouse Speed` 的 `Aim speed` 区间。要改变波形、快慢或两层的相对贡献，编辑对应的 Layer。

```text
Noise Layer (Sinus) → Noise Layer (Noise) → Mouse Speed 的 Aim speed
Mouse Speed 的 Motion → Noise3 的 Motion
```

- 每个 `Noise Layer` 只生成一层。可在粉色线上插入另一层，或点已有层左侧的 `Layers` 继续添加。每个参数最多接 12 层，按从上游到下游的顺序采样并归一化。一层独用时占比为 100%。
- `Sinus` 使用 Frequency，`Noise` 使用 Rate of change。打开 Dynamic interval 后，区间、调制波形、调制速度和 Sharpness 会显示在这张卡上。
- 未接线的层输入会采用原始默认层。点输入，选择 **Edit default layer** 或 **Edit all … default layers**，即可按原值生成节点。Disturbance 默认有 3 层，Axis Overshoot 的 Miss 默认有 2 层。选择 **Add Noise Layer** 可以从一层重新构建。断开整条线会恢复该参数的默认层。
- 一组层可以分给多个参数。每个参数使用独立的采样状态，保留原来的 50 ms 或 16.6 ms 更新节奏。共享部分层、占比不同时标题显示 Shared，悬停标题可分别查看。
- 随机区间旁的环形箭头切换 **No repeats**，点亮时尽量避免连续抽到同一数值。

**组合选点。** 打开 **Presets → Prediction / Noise3**，选中 `BestVec` 和 `Mid`，分别调节当前 Yaw 和 Predicted yaw 的 `Strength`。标题显示在同轴权重区间内可能占的比例。水平方向沿最短角差展开后求加权平均。某轴总权重为零时使用输入角度。只需要鼠标求解时，把 Noise3 上的 `Point selection` 切换到 `Provided`。

Noise3 主卡保留 `Point selection` 和 `Smart aim`。蓝图中可以分别接入下面四类设置。每一类都能串联多个部件，同类输出也可供多个 Noise3 使用。

| 输入 | 可连接的部件 |
| --- | --- |
| Motion | Mouse Speed、Deceleration、Disturbance、Smoothing、Resync、Axis Overshoot。过冲的 Buffer 可以接 Miss Buffer |
| Forecast | Lookahead、Time Offsets、Prediction Error、Motion Filter。Lookahead 里的 Debug prediction 显示红色目标框与蓝色玩家框 |
| Sources | 下表的各组选点。每张卡选择一个支持的轴并设置 Strength。可把几条支路接入 Join Sources 合并 |
| Axes | Axis Bounds、Shared Ticker、Axis Silence。Silence Envelope 可以接给全局或独立轴的静默时钟 |

同一个 Noise3 里，同种选点方式在同一轴上只能出现一次。把同一节点分叉后重新合并只会计算一次。若需要两套独立的同轴配置，可以分别接入两个 Noise3，再用 Mixture 混合旋转。

**37 组选点权重** 分布在四个区域。每个选点都有独立的 Strength 层输入。Circle Source 的半径、角速度和中心变化量可以分别接层。支持可见面限制的选点可以连接 Hit Surface，或在卡上开启 Restrict surface。遮挡检测使用 51 × 51 灵敏度量化射线，共享当前与预测两套可见面采样结果。

| 区域 | 可用选点节点 |
| --- | --- |
| Yaw | BestVec、Mid、NearestVec、Nearest Goal、XZ Point、Noise Point、Esound、Circle Source、Randompoint |
| Predicted yaw | 与 Yaw 一致，去掉 Esound |
| Pitch | BestVec、Mid、NearestVec、Nearest Goal、Noise Point、Future、Future Interval、Noob、Esound、Circle Source、Randompoint、Range Based |
| Predicted pitch | BestVec、Mid、NearestVec、Nearest Goal、Noise Point、Circle Source、Randompoint、Range Based |

Range Based 可以接 Reaim Timing。Randompoint 可将 Global ticker 打开，使用 Shared Ticker。Axis Silence 选 Global 可以设置公共静默时钟。各轴开启 Sync silence 时使用公共时钟，否则使用本轴的 Silence Envelope。

原实现中有两处计算结果没有传给后续步骤。默认保留这一行为。需要在鼠标子步中应用前瞻求出的加速度上限时，在 Lookahead 打开 `Apply lookahead cap`。需要把双方单独的预测误差传入过滤器时，在 Prediction Error 打开 `Apply split fail ticks`。

### 预测和后处理

在 Advance 使用这些求解器时会保留最多 23 tick 的本地快照。预测结合可获得的服务端更新、移动输入、混合卡尔曼速度估计和移动模拟。碰撞检测使用当前 Minecraft 1.21.11 世界。刚启用模块或新实体出现时可用的历史较短。预览采用独立的平地模拟。

**Post** 提供 GCD Fix、Fix Rotations、Rotation Offset、Advanced Rots、Overshoot、Aim Silence 和 Turn Limits。Fix Rotations 会搜索可达的修正角度。通过 Minimum Turn 节点调整最小角度限制。上游有唯一可追踪的 Noise2 时，修正的俯仰会反馈给后续曲线。Aim Silence 控制短时间保持角度，输出的 Silent 决定是否带动相机。

把 GCD Fix 放在最后一个改变角度的节点之后。新节点的 `Augustus` 使用原版 Advanced 灵敏度修正，按每 tick 的实际渲染帧数分配鼠标增量。`Augustus default` 是原版 Default 算法。已有配置仍可使用 Nearest 和 Truncate。
