# Nikon Z30 Android 个人相机助手 · 开发与验收方案

版本 1.4 ｜ 57 项功能 ｜ 当前仅交付代码 ｜ GitHub Actions 云端构建

> **当前没有 Nikon Z30，也没有 Android 手机。接手 AI 只负责写代码。** 交付 Android 工程源码、构建配置、自动化测试源码和 GitHub Actions 工作流。无需本地 JDK、Android SDK、模拟器、USB 设备或 GitHub 凭据。不要在本地编译、运行 Gradle、安装应用、启动模拟器或连接硬件。不要等待设备、CI 结果或仓库权限才继续开发。
>
> **职责分工**：AI 完成代码和静态核对。代码进入 GitHub 仓库后，Actions 负责安装构建依赖、编译、运行 JVM 测试与 Lint、保存调试 APK 和报告。将来有设备时再由使用者做实机验证。当前任务不要求 AI 推送、触发或监控工作流、交付二进制包或出具实测报告。后文出现的设备操作均为 App 运行逻辑或未来验收目标。

**编号约定**：带“第…节”的编号指文档章节。功能编号只对应第 5 节表格，例如“功能 4.1”是遥控快门，“第 4.1 节”是会话契约。

**编码入口**：第 2.2–2.9 节规定界面设计、页面编号和交互验收，先建立共享主题与导航，再按各阶段接入页面。第 3.4 节列出四个仓库的审查结论，第 3.5 节固定依赖和文件分工，第 4.5–4.8 节定义通信协议和测试字节，第 4.9 节定义 GPUImage 接口和算法，第 4.10–4.11 节固定业务、恢复与降级规则，第 5 节追踪全部需求。以上细化规则优先于概述。直接按 M0–M6 写代码，不要先交一份新计划。

**本版交接重点**：先按第 3.6 节完成能同时编译两种变体的最小工程，按第 4.1 节固定跨模块契约。对照第 4.11 节处理重连、删除和文件恢复，最后按第 6.2 节做源码核对。第 5 节定义交互结果，第 6.3 节只供将来持有设备的测试者使用。三个状态独立记录，写完代码不代表 CI 成功，CI 成功也不代表 Z30 实测通过。

## 1. 边界与默认决定

- 唯一目标设备为 Nikon Z30 和 Android 手机，个人免费使用。中文界面，无登录、广告、付费、服务器、遥测或在线依赖。相机热点无互联网时仍可工作。保留原功能编号，跳号代表已删。
- 只做 01 连接（5）、02 相册（12）、03 传输（12）、04 遥控（9）、06 高级拍摄（6）、07 编辑（13）。合计 57 项。第 5 节是逐项验收清单。
- 排除 05 专业监看、08 边框水印、09 AI、10 自动化工作流、11 文件管理分享、12 独立系统设置。也不做 BLE 唤醒、同路由器配对、断点续传、相机每拍一张就自动下载、实时取景、触摸或手动对焦、视频录制控制、B 门、包围曝光、焦点堆栈、完整 RAW 显影。不要恢复这些入口或引入对应权限。
- 允许在传输页选目录、在调色页通过系统选择器导入素材、在相册保存本地评分。没有手机文件管理器。遥控回看只获取本次拍摄预览。自动重连限当前用户发起的连接意图，具体见第 4.11 节。所有编辑和合成另存，唯一允许删除相机文件的入口为 2.11。
- 工程默认值可随实机调整。Android 8.0+（API 26），优先实现 USB 后端，再做相机热点后端。目标手机型号、系统版本、OTG 能力、Z30 固件、可用镜头、存储卡容量留待以后有设备时登记。若设备不满足最低版本，先记录差异再调整。本文给出的超时、尺寸、并发和性能目标是初始参数。
- 降级边界：3.6 在文件边界暂停，3.12 优先本地压缩，7.12 提取 NEF 内嵌 JPEG。均要在界面说明。不可把内嵌图称为全分辨率 RAW 显影。无法实现的项目标明受阻原因，保留编号。

## 2. 用户路径与页面

四个根页的底栏为「相机 / 相册 / 传输 / 调色」。一个 Activity，四个独立返回栈。首启展示相机页，real 提供 USB 和相机热点两个入口，mock 只提供模拟连接。没有相机也能用调色、从本地 JPEG 合成延时或星轨、查看传输历史。屏幕旋转和切换页签不重连、不重发快门。

| 页面 | 布局与操作 | 无数据或受限状态 |
|---|---|---|
| 相机 | 首页显示机型、链路、电量、卡空间及已知参数。进入遥控页才出现可写参数、快门、回看和拍摄预设。高级拍摄可从首页直接进入 | 未连接显示接线或热点步骤。参数只读显示原因，例如当前曝光模式限制。绝不画虚假取景画面 |
| 相册 | 日期分区、格式筛选、紧凑图片网格，长按进入选择。底部显示实际文件数、预估大小及下载按钮。详情页提供缩放、信息、评分、对比及更多操作 | 无卡、空卡、无匹配、断连分别显示。缓存图片标明离线，禁用相机写操作 |
| 传输 | 顶部显示保存位置、原片或压缩副本、总进度。分进行中和历史记录。每项显示文件、进度、错误、重试。已完成图片可去调色 | 空态提供去选片。目录权限失效时保留队列，允许重选 |
| 调色 | 从已下载图片或系统文件选择器载入。中央预览，下方工具条、滑杆、撤销、重置、按住看原图、导出。批量模式显示成功和失败数量 | 相机原片需要先下载。无法读取的素材逐项说明，不改原件 |

**主流程**：手机接相机 → 检查会话与能力 → 分页显示照片 → 选择组内 JPEG、NEF 或两者 → 确认文件数和目录 → 下载并校验 → 选择已下载照片 → 编辑 → 另存。返回键退出编辑前提示放弃未导出的修改。触控目标至少 48dp，错误提供下一步操作。

### 2.1 页面入口与无设备路径

| 固定入口 | 跳转与返回规则 |
|---|---|
| 相机 → 连接 | real 列出 USB 和相机热点。mock 显示“连接模拟 Z30”，直接进入虚拟会话，不请求 USB、网络或麦克风。应用内始终带模拟标记 |
| 相机 → 遥控 / 高级拍摄 | 进入遥控先准备控制会话，成功后才展示可操作参数。高级拍摄按“控制相机”和“本地合成”分组，后者断连时也可用。回看仅取本次候选预览，返回不再次发命令 |
| 相册 → 详情 / 双图对比 | 详情页提供高清、EXIF、收藏、评分和更多菜单。对比要求恰好两张有效静态图，组优先当前筛选可见的 JPEG，可切换可见的 NEF 预览。视频显示信息、缩略图与下载，不做视频编辑 |
| 相册 → 下载确认 → 传输 | 选择格式、展开实际文件、显示大小和目录后提交，返回保留筛选与滚动位置。压缩模式只允许 JPEG，混选时明确提示先移除其他格式或改为原片 |
| 传输 → 调色 / 调色 → 导入 | 已完成 JPEG 可直接编辑，NEF 先走 7.12，视频无调色入口。调色页可直接选择本地文件。取消系统选择器返回原页并保留内容 |

底栏使用 launchSingleTop、saveState、restoreState。路由只传稳定 ID。筛选、当前对象键和滚动锚点可恢复，拍摄、删除授权、连接实例不可序列化重放。目标 API 36，应用 WindowInsets 和 Scaffold 的 innerPadding 各边只消费一次，保证横屏、手势导航和键盘开启时底部操作可见。

### 2.2 视觉规范和屏幕适配

首版使用固定深色界面，主色为中性炭黑和暖黄。相册和编辑器保留中性灰背景，避免给照片染色。拍摄页突出快门和机身读数，传输页突出当前文件和下一步操作。不要增加启动广告、教程轮播、虚构设备图片、实时取景占位画面、独立设置页或主题切换。下面的示意图以 **390 × 844 dp 竖屏、系统字号 100%** 为基准，示例文件名、进度和参数只用于说明布局。

#### 颜色、字排与控件

在 ui/theme/CameraTheme.kt 中定义固定 Material 3 darkColorScheme 和扩展色。关闭动态取色。尺寸收敛到 Dimensions.kt，组件统一使用语义名称。

| 语义 | 颜色 | 用法 |
|---|---|---|
| background / canvas | #101114 / #0B0B0B | 应用底色 / 看图画布。调色画布用等 RGB 的 #181818 |
| surface / raised | #1A1C20 / #25282E | 工具区、分组底 / 选项面板、底部弹层。相邻行用细线分隔，避免每行套一张卡片 |
| divider / outline | #34373D / #858B95 | 装饰分隔线 / 必须可辨的输入边界、未选框 |
| onSurface / secondary | #F4F5F7 / #B9BFC9 | 标题、关键值 / 副标题、文件大小、辅助说明 |
| primary / onPrimary | #FFD451 / #19160D | 当前页面主按钮、选中态、滑杆有效段 / 黄色按钮文字和勾号 |
| selected / disabled | #393420 / #777D86 | 已选控件底 / 禁用图标。禁用原因仍用 secondary 正常显示 |
| success / warning / error | #69D6A4 / #FFBD71 / #FF8D91 | 配合勾、警示、错误图标和短文字。永久删除最终按钮用 #FF8D91 底、#30090B 字 |
| overlay | #000000，透明度 72% | 照片上方的局部文字底、工具条渐隐区域。图片区域不得整体加色罩，裁剪框外除外 |

- 系统中文无衬线字体。页标题 24/32sp、半粗，二级标题 18/26sp，正文及按钮 16/24sp，列表辅助信息 14/20sp，格式小标 12/16sp。关键数字 32/40sp、倒计时 56/64sp。斜线前为字号，后为行高。快门、速度、进度使用等宽数字，文件名中段省略且保留扩展名，点详情可看完整路径。
- 4dp 间距基线，页边距 16dp，组间 24dp，组内 12dp，紧邻标签 8dp。工具栏最小高 56dp，标准列表行最小 56dp，双行 72dp，主按钮最小 52dp 高、圆角 14dp，分组圆角 16dp，弹层上圆角 24dp。普通图标 24dp，交互区至少 48×48dp。使用本地 VectorDrawable，统一 2dp 线宽，不用 emoji 或联网图标。
- 底部导航最小高 72dp，四项等宽，图标上、文字下。选中项为暖黄实心图标及文字，其他项为浅灰描边。传输角标只计未结束的文件，超过 99 显示 99+，有阻塞时加感叹号和读屏说明。页面只有一个优先操作使用大面积黄底。快门使用白色圆形，避免与其他操作混淆。
- 触摸按下显示涟漪，弹层进出 180ms，选片边框和数值更新 120ms。跟随系统减少动画设置。成功用一次短反馈，错误用持久文字和可执行动作，不能只用震动、Toast 或颜色表达。照片预览更新不做反复淡入。读屏不逐帧播报进度，只在阶段变化、每 10% 和完成时播报。
- 建立 ui/components 下的 PageScaffold、ConnectionStrip、SettingRow、PrimaryAction、StatePanel、PhotoTile、SelectionBar、TransferRow、ValueSlider、ConfirmSheet。所有页面接收不可变 UiState 和 onAction，预览用固定样本。外部媒体和设备 I/O 禁止写在 Composable 或 Preview 中。

#### 布局规则

| 可用窗口 | 约束和变化 |
|---|---|
| 宽 < 360dp | 页面边距 12dp，相册 2 列。标题操作超出时将低频项收进“更多”。参数矩阵改 2 列。确认区文字换行，按钮竖排，不压缩到 48dp 以下 |
| 宽 360–599dp | 单栏，默认 3 列相册。底部固定操作区先测量，中间内容滚动。列表底部留出操作区和系统安全区，保证最后一项能完整露出 |
| 宽 ≥ 600dp | 四个根页仍用底栏。相册列数取可用宽度除以 136dp 向下取整，限制 4–8 列。连接、参数、任务表单宽不超过 560dp 并居中。传输宽 ≥ 840dp 时左列为列表，右侧 344dp 为详情，选中行有边线 |
| 横向且可用高度 < 480dp | 遥控、合成、编辑采用左右分区。右侧工具区宽为可用宽度的 40%，限制 256–360dp，内部可滚动。若剩余画布不足 240dp，改为单栏并把工具改为全屏面板。图片详情操作区可收起 |
| 大字体、分屏或键盘弹出 | 不锁系统字体比例。字号达到 150% 时关键表单改一行一项，图标旁的长文本允许换行。字号 200% 时以可完成操作为先，工具面板可全屏，数值与单位不截断。键盘出现托起确认区，隐藏底栏，不把输入框盖住 |

### 2.3 页面编号、导航与通用交互

文中 C、S、A、T、E 是界面编号，与第 5 节功能编号分开。下表列出的页面、全屏子页、弹层共用所在域的 ViewModel，不必为每个弹层建 Activity。根页为 C01、A01、T01、E01。C01 的连接成功状态见 C03，同一路由原地更新。四个入口之外不增加底栏项。

| 页面 | 目标或路由 | 类型 / 退出位置 |
|---|---|---|
| C01、C03 | camera | 相机根页，未连接 / 已连接。连接变化不主动抢占其他页签 |
| C02 | camera/connect/{method} | 连接引导子页。成功替换回根页，取消回原状态 |
| C04、C05 | camera/remote、参数 / 预设 / 回看弹层 | 全屏遥控。先收起弹层，再回 C03 |
| S01、S02、S03 | shoot、shoot/setup/{mode}、shoot/run/{runId} | 拍摄工具、配置、运行。结束后回到原配置，不重启任务 |
| S04 | shoot/compose/{kind} | 本地延时 / 星轨合成。返回 S01 |
| A01、A02 | album、筛选弹层及选择模式 | 相册根页。先收筛选、再退出选择、最后离开根页 |
| A03、A04、A05 | album/item/{key}、album/compare/{pairId}、删除确认 | 全屏详情、全屏对比、详情内危险操作。对比回 A02，详情回原滚动位置 |
| T01、T02、T03、T04 | transfer、下载确认、transfer/task/{taskId}、保存位置 | 列表根页、来源页弹层、任务详情、目录选择弹层。取消弹层返回调用者 |
| E01、E02 | edit、edit/session/{draftId} | 素材入口、全屏编辑器。带来源返回键，退出后返回导入前页面 |
| E03、E04、E05、E06 | 调节工具、裁剪、风格与预设、edit/export/{batchId} | E02 子面板及导出页。确认修改回编辑器，导出结束允许继续编辑 |

**返回与恢复**：

1. 仅四个根页显示底栏。多选用操作条替换底栏。二级页面显示返回键，系统返回与左上角同义。重复点当前页签只在已处于根页时回到列表顶部，不重置筛选或重新连接。mock 的“模拟相机”是应用内标签，根页置于标题旁，全屏时放安全区内左上角，不能冒充手机系统状态。
2. 底部弹层默认按内容包裹，最高占安全区的 90%，标题和操作区固定，内容可滚。宽屏改为不超过 480dp 的居中对话框。普通弹层点击遮罩或下滑等同取消。含永久删除或正在写机身参数的弹层禁用遮罩确认与拖拽提交。退出不得触发默认按钮。
3. 点击“去连接”“选择照片”等跨页按钮时记录 origin 和原位置。连接成功若来自相册，回 A01 并按新 epoch 重新加载。提交下载后转 T01 并定位批次，用户回相册保留筛选与锚点。拍摄、删除、导出和入队动作由显式点击触发，点击后立即锁定同一请求，旋转、重组或回退不再派发。
4. 统一反馈位置：全局连接变化在当前页顶端一行提示，单字段错误紧贴字段，单任务错误在任务行，页面级故障在内容区。首次读取超过 300ms 显示占位骨架，保留标题和返回操作。刷新不清空旧列表。空态依次排图标、标题、原因和下一步，不摆虚构演示数据。不可用项保留入口和原因，不能让用户只看到灰按钮。

### 2.4 相机页面 C01–C05

~~~text
C01 未连接                         C03 已连接
相机                 未连接        相机               USB · 已连接
────────────────────────           ────────────────────────
连接 Nikon Z30                     Nikon Z30             断开
[ USB 数据线                 › ]    电量 76%        可用 42.8 GB
[ 相机 Wi-Fi 热点            › ]    [ 浏览相册 ]      遥控拍摄 ›
上次使用 USB                       ────────────────────────
────────────────────────           ISO 400   f/3.5   1/125 s
高级拍摄                     ›     曝光补偿 0 EV      自动白平衡
本地合成无需连接相机                高级拍摄                    ›
相机      相册      传输      调色   相机      相册      传输      调色
~~~

**C01 未连接**。标题下留 24dp，放机身轮廓线图标和“连接 Nikon Z30”。两个 72dp 高的可点行各有图标、名称、条件和箭头。USB 副文案“需要数据线和手机 OTG”，Wi-Fi 副文案“先连接相机创建的热点”。上次方式只做标记，不擅自连接。无 USB Host 时保留说明并突出 Wi-Fi。下方“高级拍摄”保持可进入。mock 用单一“连接模拟 Z30”替换两个真实入口，说明使用本地样本。

**C02 连接引导**。顶部返回和方式名，中部为有序步骤，底部显示当前阶段、主操作和取消。步骤完成后改为勾号，当前步骤加文字“正在…”，失败停在具体步骤。系统授权页和 Wi-Fi 设置均调用系统组件。

| 方式 | 从上至下的步骤及主操作 | 失败及退路 |
|---|---|---|
| USB | 接线并开机 → 选择设备行 → “允许访问 USB” → 读取机型 → 打开存储。仅一台候选时预选，用户点按钮才申请权限 | 未检测到显示“检查数据线是否支持传输”与“重新检测”。拒绝后显示“重新授权”。切换至原始只读探测时沿用同页展示原因 |
| Wi-Fi | 展示机身菜单路径 → “打开手机 Wi-Fi 设置” → 返回后点“已连接，检查相机” → 网络、握手、会话、文件访问逐项反馈 | 无网关才展开 IPv4 编辑框，键盘为数字和点。地址不合法就地报错。握手或访问被拒分别提示关闭其他占用应用、检查机身授权或改用 USB。不要显示虚构 SSID 或收集热点密码 |

连接实际识别到机身但无卡时进入 C03 的“未插存储卡”，不能循环回连接页。手动取消关闭当前尝试。迟到回调不得跳页。自动重连时保留上一页，顶部显示“正在重连 2/3”和“停止”，耗尽重试显示“重新连接”。机身身份待确认时展示型号和可核实的设备摘要，不自动接续任务。

**C03 已连接**。机型、链路和“断开”在同一组，电量与可用容量各占半宽，未知值显示“未提供”。“浏览相册”为默认主操作，“遥控拍摄”为独立入口。参数摘要仅显示已读取值，MTP 只读时改为“进入遥控后读取拍摄参数”，不能在根页加载时切换后端。无卡时禁用浏览与需要写卡的操作。本地合成不受影响。断开前若有活动传输，明确提示“当前文件需重新下载”，选“继续传输”或“断开连接”。

**C04 遥控拍摄**。顶部显示返回、链路、预设。中部为有读数的参数区，底部为快门操作区。进入时若正在下载，先问“当前文件完成后暂停传输并进入遥控？”确认后显示等候状态，允许取消等候。仅由此次操作引起的暂停，退出遥控时提供“继续传输”，不覆盖用户此前的手动暂停。

~~~text
‹ 遥控拍摄              USB       预设
  机身参数                         刷新
  ISO           光圈           快门
  400           f/3.5          1/125 s
  曝光补偿                      白平衡
  +0.3 EV                       自动
  ─────────────────────────────────
  上次拍摄  [缩略图]  DSC_0123.JPG   ›
  [ 对焦 ]          ◎          [ 工具 ]
                  拍摄
~~~

- 快门外圈 88dp、内圆 68dp、间隙 6dp，正中对齐。两侧“对焦”和“工具”各至少 64dp 宽。“工具”进入 S01。未拍过隐藏回看行，不造黑色取景框。快门只响应完成的一次点击，按住不连发。发送中保持布局，内圆变为进度环，旁边显示“等待相机”或“正在写卡”。明确失败才恢复可用，结果未知时显示“请检查机身”，用户核对后才可再次拍摄。
- 参数区第一行 ISO、光圈、快门，第二行曝光补偿、白平衡。可写项显示小箭头，只读项显示锁和原因。中途换模式立即使旧选项失效。“刷新”仅重新读参数。独立 AF 不可用时写明“仅支持随快门对焦”或“机身未提供独立对焦”，不得启动拍摄代替 AF。

**C05 参数、预设与回看**。三种面板互斥，返回均回 C04。

| 面板 | 布局、提交与反馈 |
|---|---|
| 参数 | 标题右侧显示当前机身值。离散值用单选列表并滚到当前项，范围型用带步长的滑杆、加减键和大号读数。拖动只修改草稿，点“应用”发送一次。写入后按机身回读刷新，不符时并列请求值与实际值，保留实际值 |
| 拍摄预设 | “保存当前参数” → 输入 1–32 个非空白字符的名称 → 勾选当前已知参数 → 保存。重名提示更名或覆盖。点预设预览“当前 → 目标”，不可写项显示“跳过”，点“应用可用项”后逐行给出结果。无可用项时不可提交 |
| 拍摄回看 | 新结果先更新 C04 的缩略行。用户点开后全屏适配，顶部文件名和格式，底部“返回拍摄”。同组优先 JPEG，多候选先展示缩略列表让用户辨认。取预览失败只给“重试预览”，不提供自动重拍 |

### 2.5 高级拍摄与本地合成 S01–S04

**S01 工具目录**。标题“高级拍摄”。按“控制相机”和“本地合成”分组，每行 72dp，左侧 24dp 图标，中间名称和一句用途，右侧箭头。前组顺序为倒计时、间隔拍摄、定时拍摄、声控快门。无可用机身时组首显示“连接后可用”和“去连接”。后组依次为延时合成、星轨合成，明确标签“使用本地 JPEG”。不得把已拍素材自动导入手机。

**S02 配置页**。标题随工具切换，中间参数组和动态摘要，底部固定“开始…”及“请保持本页在前台”。来自相机首页的用户开始前也必须经过与 C04 相同的传输互斥、控制会话和能力检查。来自 C04 时复用已有会话。错误信息放在输入框下，错误未消除时不派发任务。

| 工具 | 初始值和操作 | 启动前与运行反馈 |
|---|---|---|
| 倒计时 | 默认 5 秒，提供 2、5、10 秒和自定义正整数秒。数字键盘输入，显示单位 | “开始倒计时”。运行中读数逐秒缩小，最后一秒显示 1，到零仅拍一次 |
| 间隔拍摄 | 默认每 5 秒、10 个计划点。间隔与次数都是正整数，首个点立即执行。显示“预计跨度 45 秒”，计算为 (次数−1)×间隔，使用 Long 检查溢出 | “开始间隔拍摄”。若间隔短于已知曝光时间先提示可能跳过。每个计划点显示已拍、错过、失败，不自动增加计划点 |
| 定时拍摄 | 日期选择器和 24 小时时间选择器，默认本地时间下一整分钟再加 4 分钟。显示完整年月日、时区和倒计时 | “开始等待”。保存前再次检查未来时间，系统时间或时区改变时停止倒计时并要求重新确认，不补拍 |
| 声控快门 | 顶部说明“不保存录音”，中间显示横向音量条和阈值刻线，下方显示冷却 3 秒。点“启用声控”才请求麦克风 | 授权后先校准 1 秒，显示“请保持安静”。随后显示“等待声音 / 已触发 / 冷却中 / 等待安静”。授权被拒只影响本工具。mock 提供“模拟拍手”，不能申请录音权限 |

**S03 运行与结果**。上方是工具名和当前机身状态。中间大字展示剩余秒数、下次执行时间或声控状态。间隔任务显示“已处理 4 / 10 个计划点”，下方三个并排计数“已拍 3、跳过 1、失败 0”。底部唯一固定按钮“停止拍摄”，点击立即取消尚未发出的指令。系统返回等同停止并离开，配置旋转不停止。已发出请求时显示“已停止后续拍摄，当前曝光可能仍会完成”。完成、断线或权限丢失后，原地切换到结果页，给出停止原因和“返回配置”，不自动重跑。

**S04 延时 / 星轨合成**。在同一路由按“选片 → 核对 → 合成 → 结果”前进，顶部标当前步骤，返回上一步保留仍可读的 URI。

1. “从已下载照片选择”和“选择本地 JPEG”两个入口。前者只列有效下载记录，后者用系统多选。至少两张不同的可读 JPEG。去重和不支持项列出文件名与原因，不隐式跳过后继续。
2. 顶部预览当前照片，中部水平胶片条显示序号、张数和当前文件名。按拍摄时间升序，同时间按文件名，未知时间列末尾并提示。支持选择后移除和点击检查。延时显示预计时长、10 fps、无声 MP4、目标 1080p，设备只支持 720p 时先显示实际参数。星轨列出方向和尺寸不匹配文件并阻止开始，明确要求相同机位。输出地址复用 T04。
3. 点“合成视频”或“合成星轨”后隐藏重复入口，显示当前帧、总帧数和进度。取消只清理本任务未发布文件。合成在前台运行，离开前提示“离开将停止本次合成”，退后台安全停止，保留素材选择，返回后手动从头开始。成功显示文件名、尺寸、保存目录和“完成”。失败提供具体原因和回到核对页的按钮。

### 2.6 相册、详情与删除 A01–A05

~~~text
A01 相册                           A02 选择模式
相册              筛选    选择      取消      已选 2 组      更多
[全部] [JPEG] [NEF] [视频]          [全部] [JPEG] [NEF] [视频]
今天 · 36 组                        今天 · 36 组             全选
┌──────┬──────┬──────┐             ┌──────┬──────┬──────┐
│      │      │      │             │    ① │    ② │    ○ │
│ J+N  │      │ NEF  │             │ J+N  │      │ NEF  │
└──────┴──────┴──────┘             └──────┴──────┴──────┘
      按原比例继续排列                2 个文件 · 16.8 MB
相机     相册     传输     调色       [ 对比 ]        [ 下载所选 ]
~~~

**A01 相册根页**。顶栏左标题、右“筛选”“选择”。第二行横向单选格式条固定在顶部。日期标题横跨全部列，高度最小 40dp，显示“今天 / 昨天 / 年月日”和可见组数。未知日期单列。日期下用同列宽瀑布流，照片间距 2dp、无卡片阴影，按方向校正后的比例预留空间。极端长宽比缩略图居中裁至宽高比 0.65–1.8，详情必须完整显示。网格按时间顺序放入当前最短列，读屏按时间顺序。

- 缩略图左下角标“J+N / NEF / 视频”，单 JPEG 无角标。视频有时长才显示时长。收藏用左上角心形，右下为已下载勾号，组内部分完成显示“1/2”，右上仅选择模式显示序号。小图优先保留选择、格式和下载状态，完整说明放到无障碍语义。
- 首次扫描顶部细条显示“已读取 80 个文件”，总数未知不用百分比。无图时显示平面占位与格式，加载失败可在详情重试。旧缓存显示“离线预览”，不允许按旧句柄下载或删除。无卡显示“插入存储卡后刷新”，空卡显示“存储卡里没有照片或视频”，筛选为空给“清除筛选”，未连接给“去连接”。
- “筛选”打开 A02 面板，格式与顶栏共享一个值，附加“仅收藏”和“最低星级”。星级筛选初始不限。字段之间按交集计算，底部“重置”和“显示 N 组”。取消不丢原条件，应用时只保留仍可见的选择。返回原列表时先找稳定键，找不到时回到同日期首项。

**A02 选择模式**。长按图片进入并勾选该组，“选择”进入但初始为零。点按切换选中，保持序号连续。日标题的全选只影响当天。“更多”提供“全选当前结果 / 反选当前结果 / 清空选择”。全卡未索引完时全局全选与反选禁用并显示“请等待索引完成”，允许单张选择。多选条显示组数、按当前默认格式展开后的文件数和体积。有未知大小显示“已知 8.3 MB，另 1 个大小未知”。无选择时禁用下载。仅恰好两组可预览静态照片时启用“对比”，其余情况显示原因。返回或取消清空选择，保留筛选与滚动位置。多选条不放删除按钮。

**A03 照片详情**。黑色画布，顶部返回、当前位置“12 / 36”、更多。文件名和组内 JPEG / NEF 切换居于底部工具条上方。工具条为“收藏、评分、信息、高清、下载”。标记与星级绑定当前实际文件，不写入机身。组在任一可见成员满足筛选条件时出现，信息区显示对应成员。视频改成静态封面、格式和文件信息，仅保留信息、下载、更多，不承诺远程播放。

- 单击画布切换工具显隐。适配全图时左右滑动切换同一筛选快照的前后项，首尾不循环。双击在适配与 2 倍之间切换，双指缩放以触点为中心，限制适配倍率的 1–8 倍。放大时拖动只平移，系统返回先回到适配倍率。图片切换复位缩放并取消旧加载，禁止把前一张高清结果绘到当前页。
- “评分”弹层为五个可点星和“清除评分”。“信息”按文件信息、拍摄参数、镜头和时间分组。缺失 EXIF 显示“—”，如需原件则提供“临时读取原片”，说明预计流量和不会存入相册，用户确认才读取。“高清”优先缓存，显示实际像素、下载进度和取消。NEF 明示“内嵌预览”，不能拿缩略图冒充高清图。
- “下载”打开 T02。更多菜单唯一危险操作为“从相机删除…”，图标和文字采用 error 色，与普通项隔线分开。只读 MTP 可以进入准备步骤，确认不可用或身份不明则说明原因。

**A04 双图对比**。竖屏上下等分，横屏左右等分，分隔线 1dp。两幅画面有 A / B、文件名和倍率，点按高亮当前侧。底栏为“同步缩放”（默认开）、“复位”和“完成”。同步时用相对图像中心坐标和适配倍率计算另一侧位置，禁止复用屏幕像素偏移。边界分别钳制。不同方向以完整照片为基准，不拉伸。单侧加载失败不清空另一侧。返回选择模式仍保留两项。

**A05 删除确认**。只从 A03 进入，按第 4.11 节执行，两个阶段的按钮文案不能互换。

1. 必要时先切换控制会话并重新核对对象。准备页顶部为“从相机删除”，列出当前对象或同组 JPEG、NEF，默认全不选。每行提供缩略图、完整文件名、格式、体积和保护状态，下方写“只删除相机存储卡上的所选文件，不影响已下载的副本”。不可选项给出原因。底部“取消”和“删除所选（N）”。
2. 第二层对话框标题为“永久删除 N 个相机文件？”，显示卡、目录、实际文件名及“删除后无法从本应用恢复”。默认焦点落在“取消”，危险按钮“确认永久删除”只接受主动点击。60 秒超时、旋转、切后台或断开时关闭并使原确认失效。执行中逐项显示结果。全部成功回列表，部分成功或未知保留结果明细，唯一下一步是“返回相册核对”，不显示“重试全部”。

### 2.7 传输与存储 T01–T04

~~~text
传输                              保存位置 ›
Pictures/Z30                       原片 ▾
[ 进行中  3 ]                    [ 历史 ]
今天 14:32 · 5 个文件        已完成 2 / 5
DSC_0123.NEF                         62%
━━━━━━━━━━━━━━──────────
14.2 / 22.9 MB     4.1 MB/s      约 2 秒
[ 当前文件完成后暂停 ]        [ 更多 ]
────────────────────────────────────
[缩略图] DSC_0124.JPG           等待中  ›
[缩略图] DSC_0125.MOV           等待中  ›
相机       相册       传输       调色
~~~

**T01 传输根页**。顶栏“保存位置”进入 T04。目录摘要旁“原片 / 压缩副本”只预填下一次 T02，绝不改动已入队任务。默认原片。进行中按批次升序，当前任务固定在批次头，显示完成数量、当前文件进度条、大小、速度和预计时间。历史按完成时间倒序，批次标题分别统计已保存、跳过、失败、取消。点行到 T03，历史无删除本地文件入口。空态显示“还没有传输任务”和“去相册选片”。点击通知定位到对应批次，任务已过期就显示历史，禁止重复入队。

| 任务状态 | 行内反馈 | 允许操作 |
|---|---|---|
| Queued / Resolving | 等待中 / 正在核对相机文件 | 取消此项 |
| Copying | 有可靠长度才显示百分比，未知时为活动条和已写字节。MTP 无进度时显示“正在由系统导入” | 按文件暂停、取消。请求暂停后改为“当前文件完成后暂停”，可撤销暂停请求 |
| Verifying / Publishing | 正在校验 / 正在保存。字节已传完也不显示完成勾 | 校验时允许取消，发布时显示“正在确认保存结果”并等待结果 |
| Paused / WaitingDevice / WaitingPermission | 用户已暂停、空间不足、等待原相机或目录授权失效 | 分别为继续、重新检查空间、去连接、重新授权。恢复授权不解除手动暂停 |
| NeedsReview | 待核对，显示源文件和可能存在的目标，明确“未计为成功” | “查看原因”“重新核对”。目标不明时只能保留原对象并显式另存新副本，禁止自动覆盖、删除或无条件标完成 |
| Done / Skipped | 已保存 / 已跳过重复文件，并说明实际校验级别 | 有效 JPEG 去调色，NEF 提取预览，视频只看记录。目标缺失显示“本地文件已不可用” |
| Failed / Cancelled | 失败原因与失败步骤 / 已取消 | 可恢复的失败提供“从头重试”。已取消项从相册重新选，不自动恢复 |

**T02 下载确认**。弹层依次展示选中组数、可展开的文件清单、双格式选择、输出方式、位置和总大小。选项变化即重算实际文件集合和主按钮“下载 N 个文件”。原片模式下双格式组默认 JPEG，仅在当前筛选许可时可选 NEF 或两者。单格式条目不受组选择器影响。混选压缩时要求用户明确选择“仅保留 JPEG”或“改为原片”，列出将排除的数量。压缩说明“先读取原图，再在手机生成长边不超过 2048 像素、质量 85 的副本，不节省相机传输流量”。无可写目录、已知空间不足、无文件或识别信息过期时禁用提交。确认前不创建下载任务。

**T03 任务详情**。从上到下显示缩略图与文件名、状态和阶段、尝试次数、源目录、目标 URI 的可读路径、已写和总量、开始与结束时间、校验级别及失败原因。原件与压缩副本分别标明输入、输出体积。重试说明“将从文件开头读取”。取消批次弹框列出受影响的未完成数量，明确已保存文件保留。任务进行中退出详情不取消任务。宽屏详情和列表同步更新，旋转后保持 taskId。

**T04 保存位置**。展示当前目录与“使用系统默认目录 / 选择其他目录”。API 26–28 不显示不可用的默认目录，首次保存前引导选择。返回系统目录授权后核对可写性，不能持久化时标记“仅本次可用”。取消或验证失败保留旧目录。由受阻任务发起重选时，明确展示“仅更新本批未完成项”，确认后重算去重键。已发布或待核对文件保持原位置。由 T01 发起时仅影响后续任务。导出页发起的选择仅影响当前导出，除非用户在 T01 主动修改默认值。


### 2.8 调色、裁剪与导出 E01–E06

**E01 调色根页**。标题“调色”，下方一个 16:9 中性灰区域，空态用图片轮廓和“选择一张照片开始”。主按钮“选择本地照片”，次按钮“从下载记录选择”。下半区只列有权限的已下载 JPEG 和 NEF，最多显示最近 6 张，更多通过按日期分组的选择弹层进入。没有本地库扫描、文档管理或分享。多选时在底栏上方显示“用第一张调色，应用到 N 张”，允许点缩略图指定样片。未确认之前不开始批量编辑。

- JPEG 直接进入 E02。NEF 显示“提取内嵌 JPEG”，读取后展示像素尺寸，提供“用预览图调色”和“仅保存 JPEG”。任一边小于 1024 像素先提示“这是相机内嵌的小尺寸预览”。无可用预览时保留原始 NEF，返回选片。混合导入按文件列出成功和失败原因，用户确认后只处理可用项。
- 系统文件选择器取消保留草稿。导入失败在该图片的位置显示“文件无法打开”与“重新选择”，不覆盖已选样片。离开应用后失去读取权限时重新选择并核对输入，不能复用错误路径。

**E02 编辑器**。全屏无底栏，画布优先，中性色画布周围不使用彩色渐变。纵向排版如下。

~~~text
‹      DSC_0123.JPG       撤销   重置   导出
────────────────────────────────────────
│                                      │
│        按比例适配的只读照片预览         │
│                                      │
│  预览 1600 px                按住原图 │
────────────────────────────────────────
[基本]   色彩    HSL    曲线    裁剪    风格 ›
     曝光      亮度     对比度     饱和度
亮度                                 +15
[−]  ───────────┼───●─────────       [+]
              重置此项
~~~

- 顶栏最小 56dp，左返回，中间文件名，右侧撤销、全部重置、导出。窄屏先将重置收进更多。顶部“导出”是黄底主操作。画布占剩余空间，常规竖屏目标为内容高度的 55%–65%。工具条 56dp 高、下方功能区通常 156–232dp，曲线可扩展至 300dp。可用高度不足时收起非当前参数说明或打开全屏调整面板，不遮挡滑杆。
- 画布适配、捏合、双击与 A03 一致，禁止左右滑动切换编辑对象。按住“原图”单独按钮时临时旁路全部调色步骤，保持裁剪、旋转、位移和倍率，左上显示“原图”。抬手、手势取消、焦点离开、切工具或旋转立刻恢复。为读屏提供“切换原图 / 返回效果图”语义操作。拖动滑杆时不接受画布平移。
- 固定工具顺序为“基本、色彩、HSL、曲线、裁剪、风格、预设”。横向可滚，当前项下方 2dp 黄线，选项自动滚入可视范围。更改项加小点和“已修改”说明。滑动时只保留最新预览，显示当前数值，超过 300ms 时在画布角落显示“更新预览”，始终保留上一帧。
- 点“撤销”退回最近一次完整手势或已应用的工具操作，栈空禁用。“全部重置”二次确认并作为一次可撤销操作。离开存在未导出改动的会话时显示“放弃未导出的修改？”和“继续编辑 / 放弃修改”。导出只把对应配方版本标记为已保存，旧版本导出完成不得清除新改动。

**E03 基本、色彩、HSL 与曲线**。普通参数为一排可横滑选择的名称、一条滑杆和两侧步进键。滑杆上方为名称与带符号数字。点数字可输入，失焦或回车时验证范围，越界给出允许区间。双击数字或点“重置此项”恢复中值。输入框关闭键盘后返回原工具。显示值与第 4.9 节配方值按下表一一映射。

| 入口 | UI 参数、默认和步长 | 写入配方或交互规则 |
|---|---|---|
| 基本 | 曝光 −3.0 至 +3.0 EV，步长 0.1。亮度、对比度、饱和度、高光、阴影各 −100 至 +100，步长 1。全部默认 0 | 曝光直接写 EV。亮度、高光、阴影除以 100。对比度和饱和度为 1+显示值/100。读数为 0 时不得把画面变黑或去色 |
| 色彩 | 色温、色调均 −100 至 +100，默认 0，步长 1。两端标“冷 / 暖”“绿 / 洋红” | 分别除以 100 写 t、m。色带仅画在滑杆上，不能把相对色温显示成机身 Kelvin |
| HSL | 8 个带名称的色块，中心为 0°、45°、90°、135°、180°、225°、270°、315°。选中色块有外框和勾。每区分别显示色相、饱和度、明度 | 各区默认 0。色相 −180° 至 +180°，步长 1°。其余两项 −100 至 +100，除以 100 作为偏移量。切换色块保留其他区数值，提供“重置本色” |
| 曲线 | 顶部“总 / R / G / B”单选，中央正方形 4×4 网格，左下为 (0,0)，右上为 (255,255)。底部显示选中点输入值和输出值 | 点空白处插入节点，横坐标不得重复。拖动时限制在相邻点之间，两端仅可上下移动。点选内部节点后可删除，用数字框精调，提供重置当前通道。一次拖动只记一次撤销 |

**E04 裁剪与旋转**。暂时替换 E02 下方工具区。顶部“取消 / 裁剪 / 应用”，中间图片框外压暗 60%，框内不加遮罩。拖动时显示三等分参考线，四角和边中点有 48dp 热区，框内拖动移动选区。下方为“自由、原比例、1:1、4:3、16:9”、顺时针 90°、复位和预计输出宽高。原比例按当前旋转后的朝向计算，固定比例拖角保持比例，框始终在图片内。选区最少覆盖一个有效源像素，视觉上小于可操作热区时支持缩放画布。旋转时映射原选区并重新钳制。取消丢弃本次几何草稿，应用一次性写入旋转角和归一化裁剪框。旋转手机不改变图片角度。

**E05 风格与预设**。

- 风格底部展示同一照片的 72dp 方形小样，名称顺序“无、黑白、暖色、复古、导入 LUT”，后接已导入项目。选中项有 2dp 黄框和勾号。强度条 0–100%，首次应用默认 100%，切换时基于手动处理结果重新生成。选“无”关闭风格并隐藏强度条，不撤销基本调节。
- “导入 LUT”打开系统选择器。解析期间只锁导入项。失败显示具体原因，例如“该文件是 1D LUT，仅支持 3D .cube”，原效果保留。成功后显示文件名、阶数和强度，按内容摘要去重。同名不同内容用序号区分，取消系统选择器不清空当前 LUT。
- “预设”显示“存为个人预设”和具名列表。保存框校验 1–32 个非空白字符，冲突时要求更名或确认覆盖。每行提供重命名，选中先临时预览，再“应用”或“取消”。默认保存色彩和风格，不复制原文件、裁剪或旋转。依赖 LUT 丢失时保留当前配方，提示重新导入相同内容。相机参数预设与调色预设分开存取，永不交叉列出。

**E06 导出与批量结果**。单张与批量复用同一页面。标题“导出副本”或“批量导出 N 张”，依次显示样片、来源数量、输出格式、预计尺寸、目录和固定底部按钮。常规编辑导出为 JPEG 质量 95，只有单纯提取 NEF 预览时原样复制。内存不足时列出可行的小尺寸和预计像素，取消后返回编辑器，不静默压缩。

1. 单张编辑也可点“添加照片”进入系统多选并应用当前配方。批量清单允许移除，显示输入不可用、预览过小等逐项问题。默认关闭“同步裁剪和旋转”，样片保留自己的几何操作。开启后以每张照片校正方向后的归一化坐标预览并提示可能裁掉边缘。提交前列明实际处理张数。
2. 点“导出 N 张”冻结配方快照并禁用重复入口。执行时顶部“第 3 / 12 张”，显示当前文件名与总进度，提供“取消剩余”。退后台或主动离开暂停本地队列，已发布的副本保留，正在发布时先核对结果。回到 E01 有未完成批次时显示“继续上次导出”，用户主动继续才执行。
3. 结果页分成功、失败、取消，保留正确文件名和目标目录。失败行可展开原因，“仅重试失败项”不得重新生成成功文件。全部已完成显示“继续编辑 / 完成”。批量只有部分成功时保留未完成状态，不弹出全成功提示。

### 2.9 功能定位、页面状态与界面验收

**功能归属表**。每个功能只列一个主要交付界面，辅助入口见上文。接手 AI 按第 5 节编号检查是否真正可到达，不能用只有回调名称的空按钮替代。

| 页面 | 主责功能编号 |
|---|---|
| C01–C03 | 1.1、1.2、1.5、1.6、1.7 |
| C04–C05 | 4.1、4.4、4.5、4.6、4.7、4.8、4.9、4.12、4.13 |
| S01–S03 | 6.1、6.2、6.8、6.9 |
| S04 | 6.3、6.7 |
| A01–A02 | 2.1、2.4、2.5、2.6、2.10、2.12 |
| A03–A05 | 2.2、2.3、2.7、2.8、2.9、2.11 |
| T01、T03 | 3.5、3.6、3.8、3.9、3.13、3.14 |
| T02、T04 | 3.1、3.2、3.3、3.4、3.11、3.12 |
| E01–E04 | 7.1、7.2、7.3、7.4、7.10、7.12、7.13、7.14 |
| E05–E06 | 7.5、7.6、7.7、7.8、7.9 |

**交付到源码的界面检查**：

- 各根页保留域 ViewModel，子页面按 route 拆成无状态 Screen 或 Sheet。组件入参为不可变状态和事件函数。页面标签用编号，例如 C04、A03、E02。关键控件提供稳定的 testTag，例如 C04.shutter、A02.download、A05.confirm、T01.pause、E02.original、E06.export。列表标签使用稳定业务键，不能使用位置。testTag 不替代中文读屏标签。
- Compose Preview 数据放 src/debug，禁止把测试素材写进真实逻辑。至少提供断开、已连接、无卡、选中双格式、文件传输中、目录失效、编辑器和批量部分失败八种固定预览。不可用系统服务用纯状态展示，不要求本地运行 Preview。
- 屏幕适配用 320×640、390×844、844×390、840×1000 dp 四种样本，分别检查 100%、150%、200% 字号。不能靠像素绝对定位完成线框。图片不拉伸，长文件名与大数值不会挤掉动作，键盘打开后能确认或取消，所有不可逆操作均可用返回键安全退出确认阶段。
- TalkBack 焦点按标题、内容、操作区移动。选择项播报文件名、格式、选中与否、星级和下载状态。图标按钮提供动词标签，滑杆有范围和当前值，曲线可用数字编辑，删除确认焦点先落“取消”。图片上的小图标如未提供独立 48dp 热区，仅作为标记。
- 第 6 节的代码交付范围不变。下列 UI 用例写进 src/androidTestMock，默认工作流仅编译。用 fake 状态与计数器断言无重复提交，不能将 Preview、截图或编译成功当作交互实测。

| UI 用例 | 输入与可见结果 |
|---|---|
| U01 | C01 用模拟入口连接，C03 显示模拟标记。断连重试期间点停止，晚到的连接成功不跳页。真实权限弹窗出现次数为零 |
| U02 | C04 拍摄中旋转一次并连续点击，发送计数为 1。结果未知只允许核对，失败预览重试不新增快门命令 |
| U03 | S02 间隔配置输入 0 时显示就地错误。S03 运行中旋转保持进度，返回立即停止。无设备仍可进入 S04 |
| U04 | A01 仅筛 NEF，A02 长按到 T02 不得自动加入 JPEG。取消后滚动、筛选、选中数恢复。对比复位后两侧恢复全图 |
| U05 | A05 第一层无默认勾选，第二层按返回、超时或旋转均零删除。通过模拟确认只处理明确勾选的文件 |
| U06 | T01 当前文件未结束时点击暂停显示待暂停。T04 撤销授权再恢复后不解除用户暂停。T03 未核对文件不能显示绿色成功 |
| U07 | E03 调亮度一轮手势产生一次撤销。E04 取消不改变配方。E05 导入错误 LUT 保留旧效果。E02 按住原图手势中断后恢复效果 |
| U08 | E06 三张中一张失败，返回结果显示两张成功。重试只执行失败项，已输出文件名和 URI 不变 |

## 3. 实施顺序和完成条件

以下顺序用于安排编码工作。每阶段依据源代码和测试用例是否齐备继续，不以实际编译或设备结果作为门槛。某个命令缺少可靠资料时，隔离该能力并继续其他功能。

| 阶段 | AI 编码任务 | 仅检查源码即可判断的完成条件 |
|---|---|---|
| M0 工程 | 以 Z30Assistant 为仓库根目录，搭建双变体、第 2.2 节主题组件、第 2.3 节路由、四个根页、依赖注入和第 3.2 节工作流 | 两套实现各有入口，包名、Gradle 任务与 CI 路径一致。工程不依赖本机绝对路径 |
| M1 连接 | 编写 01、两种真实通信适配器、协议编解码和模拟设备 | 有只读会话、能力查询、列卡、缩略图、文件流的完整调用链和字节级测试，不用设备响应样本也能构造合法及异常输入 |
| M2 相册与下载 | 实现 02、03 的 UI、持久层、队列、通知、删除确认和校验 | 覆盖同名、断线、授权、磁盘不足、取消删除、进程恢复等测试用例。删除测试只能对内存模拟对象执行 |
| M3 遥控 | 实现 04 的参数、快门、事件回看、能力限制与预设 | 有命令来源、读写校验和超时不重发用例。未确定的扩展操作明确返回不可用 |
| M4 拍摄工具 | 实现 06 调度、本地合成和声音触发 | 时间、声音输入、编码器和相机均可替换，包含取消、断线、错过计划点的测试 |
| M5 编辑 | 实现 07 调色管线、导出、批处理与预设 | 有恒等映射、方向、异常输入、源文件只读等测试，Android 专属部分可单独测试 |
| M6 源码交付 | 对照第 2.9 节和第 5 节逐号检查界面入口、实现、测试和已知限制，检查工作流配置 | 交付代码与简短摘要。标出未实现、受限项及原因，不生成本地 APK，不以真机缺失为由中断交付 |

### 3.1 工程落地

直接在工程配置中锁定以下基线，由 Actions 验证兼容性。JDK 17、Gradle 8.11.1、AGP 8.10.1、Kotlin 2.1.21、同版 Compose 编译插件、compileSdk / targetSdk 36、minSdk 26、JVM 17。AndroidX Compose Material 3、Navigation、Lifecycle、Room（使用 kapt）、DataStore、ExifInterface、Coroutines 和 JUnit。使用版本目录 gradle/libs.versions.toml 固定所有库版本，不使用动态版本。优先采用平台 API，首版不要求 NDK。只从官方仓库取依赖。

namespace 与基础 applicationId 均为 local.z30.assistant。单 app 模块按职责分包，先避免多模块配置开销。按 device 维度建立 mock 和 real 两个 flavor，mock 增加 .mock 后缀并永久显示「模拟相机」。当前 CI 构建 mockDebug 和 realDebug，不配置发布签名。模拟实现放 src/mock，真实通信放 src/real，公共接口和 UI 放 src/main。

~~~text
Z30Assistant/
  app/src/main/java/local/z30/assistant/
    app/                 Application、手工依赖注入、导航
    camera/              契约、状态机、能力表、单会话命令队列
    catalog/             枚举、身份匹配、分组、缩略图缓存
    transfer/            队列、执行器接口、输出目标、校验
    shoot/               遥控、参数、拍摄调度、视频和星轨合成
    edit/                配方、渲染、LUT、NEF 预览、导出
    data/                Room 数据库、迁移、偏好
    ui/{theme,components,camera,shoot,album,transfer,edit}/
  app/src/real/java/.../camera/{usb,network}/
  app/src/real/java/.../transfer/TransferService.kt
  app/src/mock/java/.../camera/
  app/src/{test,androidTest}/
  .github/workflows/android.yml
  settings.gradle.kts
  build.gradle.kts
  gradle.properties
  gradle/libs.versions.toml
  app/build.gradle.kts
~~~

### 3.2 GitHub Actions 构建约定

如果仓库已有 Android 工作流，复用并补齐任务，不重复创建。新仓库将以下内容写入仓库根部的 `.github/workflows/android.yml`。示例假定 `settings.gradle.kts` 与 `app/` 在仓库根目录。如果使用子目录，工作流仍放仓库根部，在 job 中设置 `defaults.run.working-directory` 并给上传路径加工程前缀。工作流文件属于代码交付范围，不需要 AI 访问 GitHub。

工作流已包含第 4.9 节的原生库排除检查。示例使用 GitHub.com 托管的 Ubuntu runner。由 setup-gradle 在云端提供固定版本 Gradle，新建项目无需 AI 本地生成 Wrapper 或提交占位 JAR。若已有完整可信的同版本 Wrapper，可统一改用 `./gradlew`。不提交 local.properties、.gradle、build 目录、私钥、签名密码、设备凭证或私人素材。

~~~yaml
name: Android CI
on:
  push:
  pull_request:
  workflow_dispatch:

permissions:
  contents: read

jobs:
  android:
    runs-on: ubuntu-24.04
    timeout-minutes: 45
    steps:
      - uses: actions/checkout@v7
        with:
          persist-credentials: false
      - uses: actions/setup-java@v6
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v6
        with:
          gradle-version: '8.11.1'
      - name: Install Android SDK packages
        run: |
          "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" "platforms;android-36" "build-tools;35.0.0"
      - name: Compile both variants
        run: gradle --no-daemon --stacktrace :app:assembleMockDebug :app:assembleRealDebug
      - name: Verify GPUImage native library exclusion
        run: |
          for apk in app/build/outputs/apk/{mock,real}/debug/*.apk; do
            unzip -Z1 "$apk" > "$RUNNER_TEMP/z30-entries.txt"
            if grep -q '/libyuv-decoder\.so$' "$RUNNER_TEMP/z30-entries.txt"; then
              echo "Unexpected GPUImage JNI library in $apk"
              exit 1
            fi
          done
      - name: Compile mock instrumentation tests without running a device
        run: gradle --no-daemon --stacktrace :app:assembleMockDebugAndroidTest
      - name: Run JVM tests and lint
        run: |
          gradle --no-daemon --continue --stacktrace \
            :app:testMockDebugUnitTest :app:testRealDebugUnitTest \
            :app:lintMockDebug :app:lintRealDebug
      - name: Archive test and lint reports
        if: always()
        uses: actions/upload-artifact@v7
        with:
          name: android-reports
          path: |
            app/build/reports/
            app/build/test-results/
            app/schemas/
          if-no-files-found: warn
          retention-days: 14
      - name: Require nonempty passing JVM suites and Room schemas
        run: |
          python3 - <<'PY'
          from pathlib import Path
          from xml.etree import ElementTree
          for variant in ("Mock", "Real"):
              root = Path(f"app/build/test-results/test{variant}DebugUnitTest")
              cases = [case for report in root.glob("TEST-*.xml")
                       for case in ElementTree.parse(report).iter("testcase")]
              passed = [c for c in cases if all(c.find(t) is None for t in ("skipped","failure","error"))]
              if not passed:
                  raise SystemExit(f"No passing JVM tests for {variant}")
              print(variant, len(passed), "passed")
          if not any(Path("app/schemas").rglob("*.json")):
              raise SystemExit("No Room schema exported")
          PY
      - name: Check outputs and create checksums
        run: |
          cd app/build/outputs/apk
          sha256sum mock/debug/*.apk real/debug/*.apk > SHA256SUMS
      - name: Archive debug APKs
        uses: actions/upload-artifact@v7
        with:
          name: z30-debug
          path: |
            app/build/outputs/apk/mock/debug/*.apk
            app/build/outputs/apk/real/debug/*.apk
            app/build/outputs/apk/SHA256SUMS
          if-no-files-found: error
          retention-days: 14
~~~

- **触发和结果**：推送、拉取请求或仓库端手动触发。CI 失败保留已有报告，不掩盖失败。全部检查成功后，从对应 Actions 运行的 Artifacts 下载 z30-debug。mockDebug 提供虚拟相机，realDebug 使用真实后端。两者都属于调试包。临时 runner 的调试密钥可能不同，不保证跨运行覆盖安装。本期不配置正式签名、发布或自动部署。
- **测试分层**：公共 JVM 测试放 src/test，分变体测试放 src/testMock 和 src/testReal。mockDebug 表示使用模拟相机的 Android 包，构建这个包不会自动启动 UI。默认工作流执行 JVM 测试和 Lint，另编译 mock 的仪器测试 APK 检查代码引用，不启动设备。依赖 Android 系统的测试源码放 src/androidTest 或 src/androidTestMock，不调用 connectedAndroidTest、adb 或依赖实体 USB、麦克风、真实热点的任务。
- **出错处理**：如后续收到 CI 日志，先区分 runner 环境、依赖解析、Kotlin 编译、测试断言、Lint 和上传路径问题。根据第一处实际错误修改代码，保持真实构建和检查任务，不用跳过测试、关闭 Lint 或以模拟代码替换 real 来换取通过。没有日志时仅标注“云端未验证”。

### 3.3 无设备时如何实现真实链路

1. 在 main 中抽象字节读写、时钟、文件目标、网络选择、设备授权和事件来源。协议层只依赖接口。real 注入 Android USB、网络、存储和媒体 API，mock 注入内存实现。Android 包装层负责把平台异常转换成领域错误。
2. 使用可编排的 ScriptedTransport 回放虚构协议帧，校验发出的事务号、操作码、参数及调用顺序。为成功、拒绝、短读、无响应、数据中断、旧会话事件和相机忙各写独立用例。测试向量标为合成数据，不把它当作 Z30 抓包。测试期望值不得全部由被测编码器自身生成。
3. 真实后端必须有可追踪的实际 I/O 路径。标准指令按规格和公开实现编写，厂商扩展保留参考来源。无依据的命令返回明确的 Unsupported 和原因，UI 显示限制。禁止写死连接成功、返回虚构电量、空实现、TODO() 或 real 回退到 mock。标记受限的功能不可计作已完整实现。
4. 缺少设备时不向用户索要手机型号、序列号、相机固件、照片、USB 日志、签名密钥或 GitHub Token。可用合成图像、虚拟时钟、内存文件和字节流完成全部独立代码。

### 3.4 已完成的仓库审查和采用决定

**接手者直接实现以下决定，不再做选库或协议调研。** 链接仅供追溯，首次构建不克隆四个仓库。协议层独立用 Kotlin 编写，Android MTP 复用系统文件能力，图像层直接引用一个固定版本 Maven 依赖。Z30 机型登记、通用协议实现和实测成功属于不同证据。

| 固定快照及许可线索 | 实际读到的代码 | 对本项目的决定 |
|---|---|---|
| [NikonLink · 9a0f067](https://github.com/big-watermalon/NikonLink/tree/9a0f0672e9b1a54b4e444acc54d2da96bed34f1f)｜README 末尾写 MIT，未见独立完整许可文件 | README 记录测试组合为 Z5 和小米 K80，同时列出 Z5 接受 TCP 但未应答初始化。未列 Z30。feature-remote 为预留 | 不复制代码、不引入 Hilt、BLE 或 WorkManager。只保留连接、目录与队列分层思路。下表把已发现的偏差写成回归用例 |
| [libgphoto2 · 7119a50](https://github.com/gphoto/libgphoto2/tree/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2)｜根 COPYING 为 LGPL 2.1，ptpip.c 文件头标 LGPL 2 或后续版本 | [library.c 第 1865 行](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/library.c#L1865) 明确登记 Nikon:Z30、VID 04b0、PID 0452、PTP_CAP 和 PTP_CAP_PREVIEW。未据此推定 Wi-Fi、特定参数或当前固件可用 | 第 4.5 至 4.8 节采用该快照的协议数值与操作顺序。独立实现所需子集，不引入 C 库、libusb、JNI、NDK、配置脚本或整段源码 |
| [mmattes/ptpip · bd55342](https://github.com/mmattes/ptpip/blob/bd553421b540b4af41b833f235b60bd5d13af209/ptpip/ptpip.py)｜LICENSE 为 Apache-2.0 | Python 2 风格代码。连接建立及事件请求类可交叉核对。命令构造器写死事务号 6，使用原生宽度的 struct，数据包类把十进制 10 写成 0x10，后续若干类型亦有偏差 | 不移植、不启动 Python、不做测试预言机。固定宽度、显式小端和独立字节向量按下文执行 |
| [android-gpuimage · ceea576](https://github.com/cats-oss/android-gpuimage/tree/ceea576ec931c2968431ad46f1fb2e6d68a542e2/library/src/main/java/jp/co/cyberagent/android/gpuimage)｜README 和相关滤镜文件头均为 Apache-2.0 | gradle.properties 标 2.1.0。另行核对 Maven AAR 字段、ABI 和 ELF 段。PixelBuffer.convertToBitmap 依赖 GPUImageNativeLibrary，LookupFilter 使用固定 512×512 图集 | 直接复用 3 个公开 GLSL 常量，排除旧 JNI 库。第 4.9 节规定 CPU 基准实现、GPU 接入和失败回退。不可直接把 .cube 文件传给 LookupFilter |

**必须避免的四个可复现偏差**

1. [PtpIpClient.kt L43–90](https://github.com/big-watermalon/NikonLink/blob/9a0f0672e9b1a54b4e444acc54d2da96bed34f1f/feature-connection/src/main/java/com/nikonlink/connection/wifi/PtpIpClient.kt#L43-L90) 把命令确认按类型 3 判断，在同一输出流继续写事件请求。测试要求收到类型 2 后才建第二条 TCP，类型 3 只能写到事件连接。错误类型必须终止握手。
2. 同文件 L157–195 使用名字长度前缀、缺版本字段、请求缺数据阶段字段且把连接号用于事务。测试用第 4.8 节精确字节断言，三种编号不可混用。
3. [BrowserViewModel.kt L134–168](https://github.com/big-watermalon/NikonLink/blob/9a0f0672e9b1a54b4e444acc54d2da96bed34f1f/feature-browser/src/main/java/com/nikonlink/browser/ui/BrowserViewModel.kt#L134-L168) 指定固定存储 ID，拼出文件名、大小、时间。真实列表必须由 StorageIDs、Handles、ObjectInfo 得出。无数据时显示缺失，严禁造值。
4. [TransferWorker.kt L55–67](https://github.com/big-watermalon/NikonLink/blob/9a0f0672e9b1a54b4e444acc54d2da96bed34f1f/feature-transfer/src/main/java/com/nikonlink/transfer/worker/TransferWorker.kt#L55-L67) 用路径 hashCode 作句柄，并让文件经过整块字节数组。测试构造与哈希无关的句柄 0x12345678，断言线上实际参数和分块写入，跨会话重查。

### 3.5 固定工程配置和编码清单

沿用 3.1 版本。只在 settings 的插件仓库用 google、mavenCentral、gradlePluginPortal，依赖仓库用 google 和 mavenCentral。应用 com.android.application、org.jetbrains.kotlin.android、org.jetbrains.kotlin.plugin.compose、org.jetbrains.kotlin.kapt，开启 buildFeatures.compose。使用普通 kapt，不同时启动 KSP。启用 androidx.room Gradle 插件 2.7.2，使用 room { schemaDirectory("$projectDir/schemas") }，与 kapt 的 room-compiler 配合，不重复设置 schemaLocation。v1 禁用破坏性迁移。新项目由 CI 生成 schema 并上传报告，首轮源码交付不伪造 JSON。未来修改数据库版本前先从已验证构建保存并提交旧 schema，补迁移和迁移测试。

| 版本目录项目 | 固定坐标或版本 |
|---|---|
| Compose | androidx.compose:compose-bom:2024.12.01 作为 implementation 与 androidTestImplementation 的 platform。ui、foundation、material3、ui-tooling-preview 跟随 BOM。debug 用 ui-tooling、ui-test-manifest，仪器测试用 ui-test-junit4 |
| Activity、生命周期和导航 | androidx.activity:activity-compose:1.10.1，androidx.lifecycle 的 lifecycle-runtime-compose 与 lifecycle-viewmodel-compose 均为 2.8.7，androidx.navigation:navigation-compose:2.8.9，androidx.core:core-ktx:1.15.0 |
| 持久化及平台 | androidx.room 的 room-runtime、room-ktx、kapt(room-compiler) 均为 2.7.2，androidx.datastore:datastore-preferences:1.1.4，androidx.exifinterface:exifinterface:1.4.1，androidx.documentfile:documentfile:1.0.1 |
| 异步与测试 | org.jetbrains.kotlinx 的 kotlinx-coroutines-android 与 kotlinx-coroutines-test 均为 1.10.2，junit:junit:4.13.2，androidx.test:runner:1.6.2，androidx.test.ext:junit:1.2.1。测试 runner 为 androidx.test.runner.AndroidJUnitRunner |
| 图像 | jp.co.cyberagent.android:gpuimage:2.1.0，具体限制见 4.9。配方序列化用 org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1 配同版 Kotlin 序列化插件 2.1.21 |

版本为选定的构建基线，未在本次文档工作中跑 Gradle。所有共享 Kotlin 文件放 src/main/java/local/z30/assistant 下。以下类名和依赖方向作为编码任务单，按行实现。

| 顺序 | 文件和职责 | 配套测试 |
|---|---|---|
| 1 | camera/model/Types.kt 定义 Target、ObjectRef、RemoteFile、DeviceCaps、PropertyDescriptor、CameraError。camera/ptp/LeReader.kt、LeWriter.kt、DatasetCodec.kt、Operation.kt 纯 Kotlin，不引用 android.* | DatasetCodecTest 测长度、符号、截断、空字符串及数组上限 |
| 2 | camera/ptp/ByteChannel.kt 提供 readExactly、writeAll、close。UsbContainerCodec.kt 和 PtpIpCodec.kt 分别封包。TransactionEngine.kt 独占事务号及响应检查，PtpOperations.kt 映射第 4.6 节。流式协议通过 OutputTarget 的 DataSink 写文件，MTP 走同一目标的描述符入口 | FrameVectorTest、SessionTest、ScriptedTransportTest 跑第 4.8 节 |
| 3 | src/real 下写 UsbPermissionBroker、UsbBulkChannel、MtpReadPort、WifiNetworkSelector、BoundSocketChannel、RealCameraPort。src/mock 下写 FakeCameraPort、ScenarioCatalog。两套源集各提供同包名 CameraFactory.create(context)，main 不引用具体后端 | testReal 用注入通道，不枚举设备。testMock 校验合成相册和错误场景 |
| 4 | camera/CameraSessionManager、camera/nikon/NikonControl、EventRouter、CapabilityResolver。data/AppDb、CatalogDao、TransferDao、PresetDao、ProfileStore。app/AppContainer 统一管理单例 | SessionRaceTest、PropertyCodecTest、NoReplayTest |
| 5 | catalog/CatalogRepository、PairResolver、ThumbnailStore。transfer/QueueRunner、TransferExecutor、MediaStoreTarget、SafTarget、PublishRecovery。业务层通过 DAO 接口及假存储做 JVM 测试 | PairResolverTest、TransferRecoveryTest、DeleteGuardTest |
| 6 | shoot/ShotCoordinator、IntervalScheduler、SoundTrigger、TimelapseEncoder、StarTrailComposer。edit/EditRecipe、CpuPipeline、GpuPass、CubeReader、NefPreviewReader、ExportQueue | VirtualClockTest、SoundGateTest、ColorMathTest、CubeReaderTest、NefBoundsTest |
| 7 | 四个根页各设 Route、ViewModel、不可变 UiState。子页与弹层按第 2.3 节分组，ui/shoot 属于相机导航栈。根导航传递数据库 ID 或 URI 的稳定键，禁止 Bundle 放 Bitmap。ViewModel 调用仓库，仓库不持 Activity，页面使用 collectAsStateWithLifecycle | 导航、取消删除、拒绝授权和批量导出 UI 用例放 src/androidTestMock，默认 CI 仅编译 |


### 3.6 工程装配细则

**根目录**：settings.gradle.kts 只 include(":app")，仓库统一在 settings 配置。根 build.gradle.kts 对 3.5 中的插件使用版本目录和 apply false，app 模块逐个应用，包含 serialization、kapt 与 Room。gradle.properties 设置 android.useAndroidX=true。Java sourceCompatibility、targetCompatibility 与 Kotlin compilerOptions.jvmTarget 都为 17。首版 versionCode=1，versionName="0.1.0"。不要依赖未生成的 BuildConfig 字段。四个入口使用 Material 3，应用主题用系统无 ActionBar 主题承载 Compose，不引用未引入的 XML 主题或图标库。

~~~kotlin
// app/build.gradle.kts 的 android 块片段。与 4.9 的 packaging 配置合并。
android {
    namespace = "local.z30.assistant"
    compileSdk = 36
    defaultConfig {
        applicationId = "local.z30.assistant"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    flavorDimensions += "device"
    productFlavors {
        create("mock") { dimension = "device"; applicationIdSuffix = ".mock" }
        create("real") { dimension = "device" }
    }
    buildFeatures { compose = true }
}
~~~

**源集和依赖方向**：两种 flavor 分别提供同名的 camera.CameraFactory，返回 main 定义的 CameraPort。另设 PlatformBindings，各 flavor 创建 main 定义的 TransferExecutor 与 AudioInput。仅 real 包含 TransferService、真实麦克风和需要权限的系统调用，mock 不编译这些类。协议、属性、状态机、命令调度和编解码均在 main，具体 USB 和 Socket 只在 real。共享测试夹具放 src/test，不从 main 引用 src/mock。testReal 不得引用 FakeCameraPort，使用测试源集的 ScriptedTransport 或 TestPort。mock 和 real 共用同一套数据库字段，数据库按应用 ID 自然隔离。

| 文件 | 必须配置 |
|---|---|
| src/main/AndroidManifest.xml | 注册 .app.Z30Application、唯一 MAIN/LAUNCHER .app.MainActivity（exported=true）。allowBackup=false，不请求存储或手机相机权限。main 不引用 real 独有的类 |
| src/real/AndroidManifest.xml | USB host、麦克风均 required=false。声明 INTERNET、ACCESS_NETWORK_STATE、CHANGE_NETWORK_STATE、FOREGROUND_SERVICE、FOREGROUND_SERVICE_CONNECTED_DEVICE、POST_NOTIFICATIONS、RECORD_AUDIO。仅 real 注册 .transfer.TransferService，exported=false， foregroundServiceType="connectedDevice"。只在用户启动声控时申请录音 |
| src/mock/AndroidManifest.xml | 不继承 real 权限。使用进程内的模拟任务执行器与合成声音输入，不启动真实前台服务。授权丢失、后台停止通过注入事件模拟，不能据此验收 3.9 |
| src/main/res | 提供中文 strings、应用名、启动主题、通知小图标。两个 flavor 名称可通过同名资源覆盖，不把 .mock 后缀硬编码进组件全限定名 |

**Android 边界**：USB 授权建立请求 ID 和当前设备快照。先注册包内回调再发带包名、唯一 requestCode 和 FLAG_IMMUTABLE 的 PendingIntent。回调须核对当前请求和设备仍在枚举结果内，以 hasPermission 为最终依据。过期、拔线、重复回调不打开会话。系统拔线广播与私有回调分开注册，按生命周期注销。Wi-Fi 仅监听 TRANSPORT_WIFI，不加 INTERNET 或 VALIDATED 能力过滤。只接受绑定到所选 Network 的 IPv4 本地地址。切换到别的热点必须重新确认。无合适网络、网关或本地网络访问被拒绝时给出明确错误，绝不改走系统默认网络。

**后台传输**：仅 real 在用户可见且已授权时由页面调用 ContextCompat.startForegroundService。创建低重要性通知通道后立即调用 ServiceCompat.startForeground，API 29+ 传 CONNECTED_DEVICE 类型，旧版传 0，随后才开始 I/O。API 34+ 用已声明的 CHANGE_NETWORK_STATE 满足 Wi-Fi 链路的类型前提，USB 另检查设备授权。API 33+ 拒绝通知仍须向系统提交前台服务通知，并提供页内操作。启动不被系统允许时只在前台传输，退后台后安全中止未完成文件并等待用户恢复。服务用 START_NOT_STICKY，暂停到达文件边界、等待设备、队列结束、取消整个批次且无可运行任务时停止服务。进程重启不在后台自行重启传输。

## 4. 核心实现契约

### 4.1 会话与设备层

通过 Application 级 CameraSessionManager 持有唯一会话，页面只发送意图和观察 StateFlow。使用单消费者协程队列串行执行相机命令，底层阻塞操作放 IO 线程。事件监听单独读取，变更请求仍进队列。每次连接、重连、后端切换和换卡都生成全新的本地 epoch（UUID），丢弃旧回调。下列为跨源集接口，real 和 mock 必须同签名。禁止用线上 PTP 会话号代替 epoch。

~~~kotlin
interface CameraPort {
    val events: Flow<CameraEvent>
    suspend fun open(target: Target, epoch: UUID): DeviceCaps
    suspend fun stores(): List<Store>
    suspend fun handles(store: Store, scope: HandleScope): List<UInt>
    suspend fun info(ref: ObjectRef): RemoteFile
    suspend fun thumb(ref: ObjectRef): ByteArray?
    suspend fun copyOriginal(ref: ObjectRef, sink: OutputTarget, progress: (Long) -> Unit): CopyResult
    suspend fun properties(): List<PropertyDescriptor>
    suspend fun write(property: PropertyId, value: CameraValue): WriteResult
    suspend fun autofocus(): CommandResult
    suspend fun capture(request: CaptureRequest): CaptureResult
    suspend fun deleteOne(confirmed: ConfirmedObject): CommandResult
    suspend fun close()
}
~~~

**契约的最小字段**（标识字段在 Room 中用 Long 或 String，避免无符号值丢失）：

| 类型 | 字段和不变量 |
|---|---|
| Target / ObjectRef | Target 为 UsbRead、UsbControl、WifiEndpoint、Simulated 四选一，具体 Android 对象留在适配器，real 拒绝 Simulated。ObjectRef=(epoch: UUID, storageId: UInt, handle: UInt)，每次发包前校验 epoch |
| DeviceCaps / HandleScope | DeviceCaps 含 epoch、backend、机型、固件、设备身份摘要、每项 capability 的状态及原因。HandleScope 为 All、Root、Children(parentHandle)，MTP 和 PTP 分别映射 0、全 1、父句柄，禁止 nullable 混用 |
| RemoteFile / OutputTarget | RemoteFile 含 ref、第 4.4 节元数据、保护状态和可空长度。OutputTarget 一次只能开启一个字节流或文件描述符，两者互斥。main 的纯协议引擎只接收 DataSink.write(bytes, offset, count)。Android 描述符由适配器打开和关闭，发布者只在关闭后校验 |
| CopyResult / CaptureRequest | CopyResult 含 sourceBytes、可空 sourceDigest、是否收到协议成功结束、长度来源。CaptureRequest 含本地 shotId、epoch、请求 AF 与否、拍前句柄快照。shotId 用于应用去重，不作为 PTP 参数发送 |
| CommandResult / CaptureResult / WriteResult | 命令返回 Accepted、Rejected(code)、UnknownOutcome。拍摄命令被接受后由协调器归并事件并输出 Confirmed、Ambiguous 或 UnknownOutcome。属性回读不符返回 Mismatch(expected, actual)，不能报告成功 |
| CameraEvent / ConfirmedObject | 事件含 epoch、code、可空 tid、params。ConfirmedObject 只能由 DeleteGuard 生成，包含随机 nonce、ref、指纹和单调时钟截止时间，只放内存。不得从路由参数、Intent 或数据库直接生成确认 |
| 异常 | 普通读失败抛含 CameraError、步骤和原始码的 CameraException，取消透传 CancellationException 并在 finally 清理。写命令已经发送但未得到终态时额外记录 UnknownOutcome，阻止重新派发 |

**线程边界**：相机队列每次只执行一次有界事务，不在消费者内向自身投递并等待任务。长流程在协调器持业务锁分步调用队列，等待拍摄事件时释放命令执行权，仅允许本次拍摄所需读操作。断连由外层直接关闭阻塞的 Socket 或 USB 资源，不能把关闭操作排在卡住的读取后。事件线程不能改数据库或直接发送控制请求。

- 状态流：Idle → WaitingPermission / WaitingNetwork → Opening → Probing → Ready → Transferring 或 Shooting → Ready。任意断开进入 Disconnected，释放资源后才允许重新打开。用户主动断开立即停止重试。设备忙等待 300、800、1500 ms 后仅重试安全读操作。连接超时初值 8 秒，普通读取 5 秒，文件传输按 30 秒无进展判断，长曝光单独计算。
- 能力表以机型、固件、链路、当前模式为维度。分别跟踪读取、缩略图、分段、删除、对焦、拍摄、事件和各参数读写。状态为未知、已声明、已验证、不支持、当前不可用。不得用 USB 成功推断 Wi-Fi 可用。探测阶段不写参数、不拍照、不删除。
- 互斥规则：文件流传输中不能插入其他命令，拍摄任务开始前提示在当前文件结束后暂停队列。拍摄期间暂停缩略图预取和删除。删除操作独占会话。切换链路先关闭旧会话。取消时安全排空响应或关闭并重建连接，避免数据帧错位。
- 统一错误：PermissionDenied、NoDevice、Unsupported、NoCard、Busy、AccessDenied、Disconnected、Timeout、NoSpace、IntegrityFailed、UnknownOutcome。界面区分重试、去授权、检查相机模式和需人工核对。快门、对焦、写参数、删除超时均不自动重发。

### 4.2 USB 实现

1. 声明 android.hardware.usb.host 为可选。通过 UsbManager 枚举，检查相机接口与端点，用户选择后通过包内显式 PendingIntent 申请授权，核对返回设备。处理拒绝、拔线、重新插入。授权后读取设备信息核实 Z30。
2. 第一条路径用 MtpDevice.open、getStorageIds、getObjectHandles、getObjectInfo、getThumbnail、importFile。递归处理目录和无父级对象，去重避免循环。禁止把整张原片读入 ByteArray。用 getDeviceInfo 的 manufacturer、model、version、serialNumber 做识别和能力展示，空值不作为可靠身份。优先使用文件描述符导入，可按目标文件增长估算进度，无法测量时显示不定进度。
3. MtpDevice 不提供通用厂商命令通道。需要控制或标准接口不可用时，另做 UsbDeviceConnection 的 PTP 实现。先关闭 MTP 并重新打开 USB，独占同一接口。识别 bulk OUT、bulk IN、可选 interrupt IN。小端容器头依次为长度 u32、类型 u16、代码 u16、事务号 u32。区分命令、数据、响应、事件，处理短读、分包、事务不匹配和错误响应。禁止同时占用两条 USB 路径。
4. 分段读取必须先验证，Android 的 getPartialObject64 是厂商扩展，不能假定 Z30 支持。大于 4 GiB 时验证长度来源和传输后端，不能用截断值或 0xffffffff 当作确切大小。无法保证正确时拒绝该文件并说明限制。

### 4.3 直连 Wi-Fi 实现

1. 引导用户在 Z30 设置菜单选择「连接至智能设备 → Wi-Fi 连接 → 建立 Wi-Fi 连接」，以实际固件文字为准。手机通过系统 Wi-Fi 页面手动连接相机 SSID，选择保留无互联网连接，返回应用。提示关闭占用会话的其他相机应用。无需蓝牙和同网计算机配对。
2. 用 ConnectivityManager 监听 Wi-Fi Network，不要求 VALIDATED。通过该网络的 socketFactory 或 bindSocket 绑定两个 TCP socket，避免蜂窝网络抢路由。优先尝试当前相机热点的 IPv4 网关，允许用户在连接页纠正地址，只访问明确选定的相机。端口 15740 为 PTP/IP 候选，需实机确认。
3. 参考 PTP/IP 格式实现 InitCommandRequest / Ack，再用返回的连接号初始化事件连接。命令通道处理 OperationRequest、StartData、Data、EndData、OperationResponse，事件通道接收相机通知，按需处理 Ping / Pong。包头总长和类型均为小端 u32。按长度循环读取，数据包流式落盘，控制包设置上限，拒绝越界、截断和错误事务号。不要直接把 USB 容器写入 TCP。
4. 请求 GetDeviceInfo，建立 OpenSession，查询 GetStorageIDs、GetStorageInfo、GetObjectHandles、GetObjectInfo、GetThumb、GetObject。应用运行时先确认设备身份及会话，再按声明查询厂商扩展。不在连接阶段下载原片，GetThumb 和 GetObject 仅按界面请求执行。若需要额外授权，按相机公开流程提示用户操作。网络连通、握手成功、可列文件、可下载须分开报告。拒绝访问时保留 USB 功能并记录失败阶段。
5. 网络丢失关闭两条 socket，注销回调。重连后重新确认相机、卡和对象身份。仅同一目标在用户会话内按 1、2、4 秒重试三次，随后显示手动重连。不得自动切换到其他相机。

### 4.4 持久化与写入规则

| 数据 | 最少字段及约束 |
|---|---|
| CameraProfile | 本机随机 ID、可验证的设备标识摘要、型号、固件、上次链路、能力快照。无稳定标识时请用户确认，禁止只按型号认设备 |
| CatalogItem | epoch、storageId、handle 为会话内键。持久指纹由设备、可用卡标识、目录、原始文件名、拍摄时间、大小组合。保存格式、宽高、原始时间字符串、分组键。handle 不跨会话复用 |
| Rating | 持久指纹、收藏、0 至 5 星。身份有歧义不自动继承 |
| TransferTask | UUID、源指纹、输出种类、压缩参数摘要、目标树 URI、临时 URI、最终 URI、状态、总字节、已写入、摘要、错误、时间。字节用 Long，活动任务做唯一约束 |
| Preset | UUID、类型 camera 或 edit、名称、schemaVersion、参数 JSON、LUT 内容摘要、更新时间。预设版本可迁移 |
| ShootingRun | 任务 ID、方式、计划数、已确认数、下一时间、状态、失败原因。重启后仅显示中断，绝不自动补拍 |

Room 事务更新队列和记录，DataStore 保存上次连接偏好与默认目录。缩略图用内存 LRU 和可回收磁盘缓存，初值为堆上限的 1/8 和 256 MiB。原片、未完成任务和用户导出文件不可当缓存清除。日志只在调试版保留脱敏错误码、耗时和命令名。

**传输状态**：Queued → Resolving → Copying → Verifying → Publishing → Done。旁路状态 Paused、WaitingDevice、WaitingPermission、NeedsReview、Failed、Cancelled、Skipped。一次传一个文件。任务结束才取下一项。进程重启按持久化的原始阶段执行 4.11 的恢复表，不能先批量重置状态。只清理由任务明确登记的临时文件。

- API 29+ 默认写 MediaStore 的 Pictures/Z30 或 Movies/Z30，使用 IS_PENDING，验证后再公开。API 26–28 和自选目录使用 ACTION_OPEN_DOCUMENT_TREE，持久化读写授权。SAF 不支持重命名时先暂存本地再复制到新文档，失败清理自己创建的残件。如提供方无法隐藏半成品，明确提示。避免同名覆盖，自动加序号。NEF 在媒体库不接受对应类型时使用用户授权目录。
- 已知尺寸做容量预检，包含临时文件与导出空间。未知容量捕获写满错误。流式写入，关闭输出后回读核对长度和 SHA-256。MTP 直接导入无法取得独立源摘要时标注“长度已核对，已记录本地摘要”。没有源哈希时不得承诺相机端逐位校验。源长度不可靠且无法确认完整时进入 NeedsReview，不公开、不自动去重。
- AndroidManifest 按需声明 INTERNET、ACCESS_NETWORK_STATE、FOREGROUND_SERVICE，API 34+ 使用 connectedDevice 类型及 FOREGROUND_SERVICE_CONNECTED_DEVICE。USB 先获得设备授权，Wi-Fi 按第 3.6 节在 real 声明 CHANGE_NETWORK_STATE，网络绑定仍仅使用用户选择的相机网络。用户在前台启动传输服务，通知提供暂停和取消，收尾 stopForeground / stopSelf。API 33+ 说明通知权限用途并处理拒绝。实际系统如启用局域网访问限制，按目标版本验证授权与拒绝路径。
- 使用系统选择器，避免广泛存储权限。仅 real 声控启动时申请 RECORD_AUDIO，停止、失焦或切后台释放麦克风。无手机相机、通讯录、定位、蓝牙或全盘权限需求。界面未激活时只允许已启动的传输继续。

### 4.5 两条传输链路的确定实现

第 4.5–4.8 节的操作、属性、事件和响应代码均为十六进制。偏移、长度、次数、时间和普通数值为十进制。PTP/IP 的包类型表使用十进制。参照 [ptpip.c](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptpip.c#L70-L130)、[usb.c](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/usb.c#L53) 和 [ptp.c](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptp.c#L2000)。协议引擎只接收 Operation(code, params, direction, payload)，direction 为 NONE、IN（相机到手机）、OUT（手机到相机）。参数至多 5 个 u32，操作码 u16。单次请求返回 responseCode、params 和可选小数据集，文件内容只下发到 sink。

**USB 决策**：用户连接后先匹配 VID=0x04B0、PID=0x0452，再匹配静态图像类 0x06、子类 1、协议 1 的接口。ID 仅为候选，最终用设备信息中的制造商和型号去掉大小写、空格及 Nikon 前缀核实 Z30。未核实时禁止写。优先 MtpReadPort 处理只读相册，首次进入遥控或打开删除准备页时，等待文件结束并关闭 MTP，重新取得连接，切换到原始 USB PTP 并保持到断开。切换后重新取句柄和能力，原删除确认失效。仅在新的控制会话完成对象重查后允许进入删除确认页。若初次 MTP 打开失败或无法列卡，释放设备后只尝试一次原始 USB 只读探测。两种后端均失败就报告两个失败阶段，禁止循环切换。切换失败尝试重开只读路径并显示原因，不做无限自动切换。

- MTP 使用 getStorageIds、getStorageInfo、getObjectHandles(store,0,-1) 获取根对象，目录递归传入真实父句柄。getObjectInfo 判定目录和类型，getThumbnail 返回 null 则显示占位。importFile(handle, ParcelFileDescriptor) 在 IO 线程直接写，检查返回值并关闭描述符。若目标不支持随机定位，暂存到私有文件。Kotlin UInt 转 Android Int 时保留位模式，负数不能一概当成错误。
- 原始 USB 选择同一接口的 bulk IN/OUT 和可选 interrupt IN。claimInterface 成功后才读写。收包先读 16 KiB 或端点最大包的整数倍至缓存，按容器长度消费，保留多余字节，不能只申请 12 字节去读包含数据的 USB 包。首版块长 16 KiB 兼容旧系统，处理头与载荷分开、零长度边界包、短写、负返回和超时。写请求与小型属性数据各自一次组装完整容器。长度包含 12 字节头，类型 1 命令、2 数据、3 响应、4 事件。数据容器代码与请求一致，响应容器代码是结果码。连接关闭顺序为停止新工作、终止读取、释放接口、关闭连接、清缓存。禁止同接口混用 MTP 和自定义 bulk。
- 只在可信长度可得时处理大文件。USB 容器长度 0xffffffff 视为扩展场景，不按这个数分配内存。原始 USB 暂不处理无法定界的超大对象，可在用户重新选择只读链路后走系统导入。目标类型不支持时逐文件报错，其他任务继续。

**PTP/IP 双通道**：同一个 Wi-Fi Network 下创建 cmd 与 evt 两个 Socket。启用 TCP_NODELAY、读取超时。由 cmd 先发起，再根据确认建立 evt。每个头部为总长 u32 和类型 u32，小端无填充。名字使用 UTF-16LE 以 00 00 终止，不带 BOM、长度前缀或 PTP 字符计数。客户端 GUID 生成一次保存原始 16 字节。使用三个独立字段 connectionNumber、ptpSessionId、transactionId，另用本地 epoch 标识连接代次。

| 类型（十进制） | 通道及头后字段 | 行为 |
|---|---|---|
| 1 / 2 | cmd 请求为 GUID[16]、名字、版本 u32=0x00010000。确认多出开头的 connectionNumber u32，后接设备 GUID、名字和版本 | 验证字段边界、名称终止和版本，保存连接号。收到 5 时读取原因 u32，不继续建连 |
| 3 / 4 | evt 请求为 connectionNumber u32，确认为空载荷 | 只有收到有效 4 才进入 PTP 会话。两连接任一失败关闭两者 |
| 6 | cmd 总长 18+4n，从绝对偏移 8 写阶段 u32，12 写操作码 u16，14 写事务 u32，18 起参数 | 对齐本次核对的 libgphoto2 做法，NONE 和 IN 取 1，OUT 取 2。IN/OUT 的判断仍由操作表控制 |
| 7 | cmd 结果码 u16、事务 u32、0 至 5 个 u32 返回值 | 可直接返回错误。IN 成功须已收到完整数据。结果码 0x2001 才允许发布 |
| 8 | evt 事件码 u16、事务 u32、0 至 3 个参数 | 独立循环投递。事件可能无对应请求，不能作为命令确认 |
| 9 / 10 / 12 | 9 为 tid u32 和长度 u64。10 与 12 均为 tid u32 后跟任意长度内容 | 允许 9 后直接 12。12 上的最后一段也必须写入，然后等 7。OUT 在 6 后发送 9 和 12，再读 7 |
| 11 / 13 / 14 | 11 为 tid u32，13 与 14 无载荷 | 11 终止相应事务并清理。收到 13 在原通道回 14，串行化写入，不增加事务号 |

每次完整读头，先转无符号再判断长度。头短于 8、应含 tid 却不足 12、控制体超过 1 MiB、响应参数非 4 的倍数均拒绝。小数据集累计最多 32 MiB，超出返回显式错误，文件按 64 KiB 缓冲流式写出。长度全 1 为未知，超过 Long.MAX_VALUE 的其他值拒绝。检查每块 tid、累计长度和最终状态。任何影响帧同步的错误都必须断开，不能把残余数据当作下一事务。连接中断不得重放写指令。

**协议状态判定**：IP 进入 AwaitFirst 后，NONE 只接收 7，IN 接受 9 或直接错误 7，OUT 由手机发送 9、12 后才等待 7。IN 收到 9 进入 Streaming，可以有零至多个 10，必须有唯一 12，再进入 AwaitResponse。提前成功、重复开始、结束后多出数据、事务不匹配一律报协议错误并废弃会话。USB 等价序列为命令 → 可选单个数据容器 → 响应。小数据包的整帧上限对 9、10、12 中的文件数据不适用，按声明长度分块读，文件字节不拼接成数组。只读重试必须从新事务和空输出开始。若文件已经写入任何字节，先废弃临时输出再从头开始新尝试，不续写。

### 4.6 会话、文件操作与数据集解析

协议数值来源为 [ptp.h](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptp.h) 和 [ptp-pack.c](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptp-pack.c#L531)。只在自定义 USB 和 PTP/IP 使用，MtpDevice 自管会话。以下代码列按十六进制。

| 代码 | 参数及方向 | 执行与返回 |
|---|---|---|
| 1001 GetDeviceInfo | 空，IN | 会话外 tid=0 读取能力。若收到 2003，先开会话再读。只要已开会话就按递增 tid 请求 |
| 1002 OpenSession | [1]，NONE | tid=0，确认成功后下一事务从 1 开始，每次递增。在即将使用 0xffffffff 前结束会话并重建，不在同一会话中绕回。201E 不抢占其他客户端，提示关闭占用应用并重新连接 |
| 1003 CloseSession | 空，NONE | 显式断开时尝试一次，在 finally 释放资源，断线时不等待 |
| 1004 / 1005 | 空 / [store]，IN | 先取 u32 数组，再逐卡读取容量及可用字节。无卡仍可查看设备页 |
| 1007 GetObjectHandles | [store,0,0]，IN | 末项 0 表示全部对象，0xffffffff 表示根级，目录查询用目录句柄。先拉所有句柄，分批取信息。根级递归时维护已见集合 |
| 1008 / 100A / 1009 | [handle]，IN | 分别解析 ObjectInfo、缩略图、完整对象。只有后者走原片输出目标。没有缩略图不得暗中批量下载原片 |
| 100B DeleteObject | [handle,0]，NONE | 仅允许非目录、非保护、句柄非 0 且非 0xffffffff 的一项。只有二次确认产生的一次性令牌可调用。核对 epoch、对象指纹、卡和会话，令牌使用前消费，失败需重新确认 |
| 1014 / 1015 / 1016 | [propertyCode]，IN / IN / OUT | 先读描述，再按原类型读写值。写入数据体只有一个属性值，不是命令参数。逐项读回 |
| 100E InitiateCapture | [0,0]，NONE | 仅在设备声明、已确认有可写卡且未选择 Nikon 路径时发送。使用默认存储和格式 |

**小端数据集**：每次读前检查 remaining。PTP 字符串的首字节为包含末尾空字符的 UTF-16 码元数，0 表示空。数组前缀为 u32 个数，先验证 count ≤ remaining / 元素宽度。属性描述的枚举数量例外，为 u16。截断须返回明确错误，不伪造字段。

- DeviceInfo 依次为标准版本 u16、厂商扩展 ID u32、扩展版本 u16、扩展描述字符串、功能模式 u16、操作/事件/属性/拍摄格式/图像格式五个 u16 数组、制造商/型号/固件/序列号四个字符串。不要将厂商 ID 等同于 USB VID。
- StorageInfo 依次为介质类型、文件系统、访问模式三个 u16，容量和空闲字节两个 u64，剩余图像数 u32，描述和卷标字符串。全 1 未知值不显示成实际容量。
- 标准 ObjectInfo 的绝对偏移为 0 存储 ID u32、4 格式 u16、6 保护 u16、8 大小 u32、12 缩略格式 u16、14/18/22 缩略字节数和宽高 u32、26/30/34 图像宽高及位深 u32、38 父句柄 u32、42 关联类型 u16、44 关联描述 u32、48 序号 u32，52 起依次文件名、拍摄时间、修改时间、关键字。0x3001 识别目录，JPEG 常见 0x3801。NEF、MOV、MP4 同时检查后缀，避免把厂商自定义格式判成 JPEG。只使用文件名最后一段，过滤控制符、路径分隔符、点目录和空名。
- 状态码映射：2001 成功，2003 会话未开，2004 事务错位，2005/200A 不支持，2009 句柄失效，200C 相机卡满，200D/200E 保护或只读，200F 拒绝，2019 忙，201C/201D 值或参数无效，201E 会话占用，A002 未合焦，A004 当前状态不允许。保留未知码用于本地显示。区分手机磁盘满与相机卡满。

### 4.7 Nikon 参数、事件和快门决策

依据 [library.c 的 Nikon 拍摄分支](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/library.c#L4465-L4489)、[config.c 的独立 AF](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/config.c#L9003) 和 [ptp.c 厂商属性查询](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptp.c#L4957-L4991)。下列为带能力判断的候选实现。不要因为列于表内就设置为 Z30 已验证。

1. 建立能力集时先用 DeviceInfo，再仅对已声明的 0x90CA 无参读 u16 数组、0x9439 参数 [0x0D] 读 u32 数组，合并可表示为 u16 且属于本应用属性白名单的条目。厂商补充失败不影响标准文件读取。
2. 属性描述体为 code u16、type u16、getSet u8、默认值、当前值、form u8。form 0 无约束描述，1 为同类型 min/max/step，2 为枚举。类型 1–8 依次为 i8/u8/i16/u16/i32/u32/i64/u64。未知类型只读。getSet=1 且有可验证范围或枚举、当前模式允许时才开放写入。离散选项直接绑定原始值，禁止由显示字符串反推编码。
3. 属性白名单和显示规则如下。当前值未知时保留原始数值并禁止误写。任何参数改变、换镜头或模式变化均使相关描述失效。预设依次处理 ISO、光圈、快门、曝光补偿、白平衡，每步重读约束，不修改拍摄模式。

| 属性 | 标准候选编码和显示 |
|---|---|
| 0x5001 电量 | 只读。仅当量纲确认 0–100 才显示百分比，否则显示档位或未知 |
| 0x5005 白平衡 | 枚举 2 自动、4 日光、5 荧光、6 钨丝灯、7 闪光灯，其他用设备值。无已验证色温属性则不开放 Kelvin |
| 0x5007 光圈 | u16 除以 100，例如 280 显示 f/2.8 |
| 0x500D 快门 | u32 单位万分之一秒，100 显示 1/100 s。特殊值、0 和超范围值不可写 |
| 0x500F ISO | u16 枚举，例如 400。自动感光度开关未确定时仅显示机身报告值，禁止虚构自动档 |
| 0x5010 曝光补偿 | i16 单位千分之一 EV，例如 -333 显示约 -0.33 EV，回写保留 -333 |

4. 独立 AF 只用声明的 0x90C1，无参数。若支持 0x90C8 DeviceReady，每 100 ms 只读查询一次，最长 5 秒。A002 标未合焦。没有明确成功事件时显示“指令已接收”，不能承诺已合焦。
5. 先占用唯一拍摄令牌再记录当前对象集，第二次点击立即忽略。提示使用单张释放模式，不能保证连拍模式只生成一张。对声明 0x9207 的 Nikon，使用双参数 [0xFFFFFFFE,0] 表示先 AF 再存卡，或 [0xFFFFFFFF,0] 表示不额外请求 AF 并存卡。第二参数固定 0，不拍到 SDRAM。仅在开始前确定没有 0x9207 且有 0x100E 时选标准路径。不得在一次点击中从一条命令失败后再发另一条。未知参数形式返回受限，禁止沿用其他型号的单参试探。
6. 首选 evt 或 interrupt 事件。支持 0x90C7 时可在等待拍摄结果且无在途事务时每 300 ms 读取一次，返回 u16 数量及每项 u16 事件码和 u32 参数，检查长度至少 2+6n。0x4002 新对象、0x4003 移除、0x4004/5 卡增减、0x4006 属性变化、0x400D 拍摄结束。多来源去重，拍摄结束不等价于对象已可读取。没有事件时按 0.5、1、2 秒间隔退避查句柄，之后每 2 秒一次，每次不多于一条请求，等待预算为曝光时长加 10 秒。超时标结果未知，停止定时队列，用户确认后才允许新拍摄。


### 4.8 可直接转成 JVM 测试的字节向量

以下为人工构造的小端测试数据，未连接真实设备。每行一个独立帧，行首标签不属于字节。将十六进制常量固定写入测试资源。编码器输出与字节常量逐字节比对，解码用固定常量喂入，不能只做编码后解码的自洽测试。

~~~text
IP_INIT         20 00 00 00 01 00 00 00 00 01 02 03 04 05 06 07 08 09 0A 0B 0C 0D 0E 0F 5A 00 00 00 00 00 01 00
IP_ACK          24 00 00 00 02 00 00 00 2A 00 00 00 10 11 12 13 14 15 16 17 18 19 1A 1B 1C 1D 1E 1F 4E 00 00 00 00 00 01 00
IP_EVT_REQ      0C 00 00 00 03 00 00 00 2A 00 00 00
IP_EVT_ACK      08 00 00 00 04 00 00 00
IP_OPEN         16 00 00 00 06 00 00 00 01 00 00 00 02 10 00 00 00 00 01 00 00 00
IP_GET          16 00 00 00 06 00 00 00 01 00 00 00 09 10 07 00 00 00 78 56 34 12
IP_START        14 00 00 00 09 00 00 00 07 00 00 00 04 00 00 00 00 00 00 00
IP_DATA         0E 00 00 00 0A 00 00 00 07 00 00 00 DE AD
IP_END          0E 00 00 00 0C 00 00 00 07 00 00 00 BE EF
IP_OK           0E 00 00 00 07 00 00 00 01 20 07 00 00 00
IP_DENIED       0E 00 00 00 07 00 00 00 0F 20 07 00 00 00
IP_SET_ISO      16 00 00 00 06 00 00 00 02 00 00 00 16 10 08 00 00 00 0F 50 00 00
USB_GET         10 00 00 00 01 00 09 10 07 00 00 00 78 56 34 12
USB_DATA        10 00 00 00 02 00 09 10 07 00 00 00 DE AD BE EF
USB_OK          0C 00 00 00 03 00 01 20 07 00 00 00
~~~

- V01 握手：名称 Z，设备名 N，连接号 42。确认事件流收到 IP_EVT_REQ，IP_OPEN 参数为 1，tid=0。将 IP_ACK 类型改为 3，断言两通道关闭或未创建，未发 OpenSession。
- V02 读文件：独立从 tid=7 开始，IP_GET 读取 0x12345678。响应按 START、DATA、END、OK 顺序。分别逐字节、合包、在每个可能边界拆成两段输入。仅在 OK 后提交 DE AD BE EF。USB 三帧的结果相同。
- V03 错误：直接返回 DENIED 时不创建可见文件。将 END 的 tid 改成 8、START 的数据长度改成 3、OK 截断一字节、头长改成 7，分别断言失败，无发布、无后续写命令。
- V04 属性：ISO 的描述体为 0F 50 04 00 01 64 00 C8 00 02 03 00 64 00 C8 00 90 01。断言默认 100、当前 200、候选 100/200/400。选择 400 产生 IP_SET_ISO，后接 tid=8 长度 2 的 StartData 和载荷 90 01 的 EndData。尝试 500 不出包。补偿值 B3 FE 应为 -333。
- V05 事件：Nikon 0x90C7 数据体 01 00 02 40 78 56 34 12 解析为一个新增对象。与 evt 通知重复到达时仅加载一次信息。把数量改为 2 则拒绝截断体。
- V06 安全边界：会话 A 已确认删除，重连 B 返回相同 handle 但不同文件，断言发送删除命令次数为零。发送快门后模拟 EOF，断言发送快门次数为一，所有计划拍摄暂停，返回 UnknownOutcome。

### 4.9 GPUImage 的实际复用边界与图像算法

已核对 [Maven Central 的 2.1.0 AAR](https://repo.maven.apache.org/maven2/jp/co/cyberagent/android/gpuimage/2.1.0/gpuimage-2.1.0.aar)，SHA-256 为 b9a8802300466569cc631f13c70224d096b1c9d8658245208af1fa20c6446b0a。包内含四个 ABI 的 libyuv-decoder.so，arm64-v8a 与 x86_64 的 PT_LOAD 对齐均为 4096，不能假定符合 [Android 16 KiB 原生库对齐要求](https://developer.android.com/guide/practices/page-sizes)。只使用已核实为 public static final String 的三个字段。禁止实例化 GPUImage、PixelBuffer 或调用 getBitmapWithFilterApplied。保留 Apache-2.0 许可文本和 Copyright (C) 2018 CyberAgent, Inc. 归属说明到 assets/licenses，避免单独设置页。

~~~kotlin
// app/build.gradle.kts，实际依赖坐标通过版本目录 libs.gpuimage 传入
dependencies { implementation(libs.gpuimage) }
android {
    packaging { jniLibs.excludes += "**/libyuv-decoder.so" }
}

// 以下放在 edit/GpuPass.kt，包 jp.co.cyberagent.android.gpuimage.filter 下分别导入三个类
val brightnessShader = GPUImageBrightnessFilter.BRIGHTNESS_FRAGMENT_SHADER
val contrastShader = GPUImageContrastFilter.CONTRAST_FRAGMENT_SHADER
val saturationShader = GPUImageSaturationFilter.SATURATION_FRAGMENT_SHADER
~~~

**实现顺序**：先写可纯 JVM 测试的 CpuPipeline，作为导出和 GPU 结果基准。然后写 GpuPass，仅在预览有这三个非中性操作时走 GPU。单独 HandlerThread 持有 EGL14 ES 2.0 上下文，两张 RGBA8 纹理和 FBO 交替。顶点着色器接收全屏四边形和 UV，输出 varying highp vec2 textureCoordinate。每次设置 inputImageTexture=0 和同名 float uniform，关闭混合，使用相同尺寸和像素中心，不做自动色域转换。读回只校正一次 Y 方向，释放 EGL 资源。无法初始化、着色器编译失败、尺寸超限或像素自检失败，本次进程全部使用 CPU。跳过中性操作，每道非中性操作与 GPU 一样做 8 位限幅舍入。

| 步骤 | 固定的输入、计算和参数 |
|---|---|
| 方向和几何 | Exif 方向 1–8 仅应用一次，旋转后按归一化边界裁剪，左上取 floor、右下取 ceil 并裁到有效范围 |
| 白平衡和明暗 | sRGB 转线性，阈值 0.04045，低段除 12.92，高段 ((c+0.055)/1.055)^2.4。温度 t、色调 m 均为 [-1,1]，RGB 分别乘 2^(0.3t+0.1m)、2^(-0.2m)、2^(-0.3t+0.1m)。曝光乘 2^EV。亮度 Y=clamp(0.2126R+0.7152G+0.0722B)。阴影 s、高光 h 为 [-1,1]，通道乘 2^(s(1-Y)^2+hY^2)，限幅后逆转换 sRGB |
| GPUImage 三步 | brightness=b，范围 [-1,1]，各通道加 b。contrast=k，范围 [0,2]，(c−0.5)k+0.5。saturation=q，范围 [0,2]，灰度 g=0.2125R+0.7154G+0.0721B，输出 g+q(c−g)。初值 0、1、1。Alpha 不变。CPU 与 GPU 用同一顺序 |
| HSL 与曲线 | RGB 转 HSL，将色相圆分成 8 个等宽区间，按相邻两个中心的环形距离线性混合调节值。无饱和度像素不染色。色相模 360，S/L 限幅。曲线固定两端横坐标、禁止重复 x，以分段线性插值预计算 256 项，先总曲线再 RGB |
| 滤镜和强度 | 内置黑白 q=0，暖色 t=0.35、q=1.08，复古 k=0.9、q=0.78、t=0.2。内置和自定义 LUT 二选一。每次从手动编辑结果计算候选图，按强度 a 输出 (1−a)原色+a候选色，不反复修改输入 |
| 三维 LUT | 每通道按 DOMAIN_MIN/MAX 归一化并截断到 [0,1]，乘 N−1。下标 r+N×(g+N×b)，每格三个 Float，取相邻 8 点三线性插值，最大索引钳制 N−1。按行解析，拒绝一维表、数量不符和非法域。不要先转成 GPUImage 固定尺寸图集 |
| 照片导出 | 首版采用 BitmapRegionDecoder 分区读取可解码 JPEG，CPU 按块处理，写入一个目标 ARGB_8888 Bitmap，Bitmap.compress JPEG 95。它仍需整张目标图内存，先用 Long 估算目标字节、工作区、方向处理及编码余量，预算取剩余堆的 60%。不足时展示可选尺寸，用户选定后再解码，不承诺任意尺寸流式编码 |

**NEF 路径**：优先 ExifInterface 返回的可用缩略图。另从可 seek 的 NEF 检查 II 或 MM、TIFF 魔数 42、首 IFD 偏移，遍历 nextIFD 和 SubIFDs(0x014A)。条目数 u16、每项 12 字节，支持 SHORT/LONG，区分 4 字节内联值与相对 TIFF 起点的偏移。收集 JPEGInterchangeFormat/Length (0x0201/0x0202) 及单段 StripOffsets/ByteCounts (0x0111/0x0117) 候选。只接受边界内、有 JPEG SOI 且解码尺寸有效的片段。维护 visited、最多 64 个目录、每目录 4096 项，所有 count×size 先检查溢出。比较所有有效候选实际像素面积，流式复制最大者。禁止把 NEF 改扩展名冒充 JPEG。未解析专有 MakerNote 时不要承诺得到相机内最大尺寸。

### 4.10 业务处理细则和可运行的模拟场景

**会话与 UI 生命周期**：在 Application 创建 AppContainer，导航和 ViewModel 只订阅同一个管理器。Activity 配置改变不销毁会话。真实和模拟后端共用队列、相册、编辑和持久化代码。切换页面时停止过期预览。用户离开拍摄页时停止持续拍摄及麦克风。用户离开准备阶段的删除确认页面时立即作废确认。旋转引起的视图重建只重新绑定。命令调度优先级依次为断开与取消、当前拍摄任务、用户打开的图片、下载队列、可见缩略图、离屏预取。优先级只在事务边界生效。通知中的取消动作必须检查 taskId。一次性 eventId 消费后不得因重新订阅再发命令。

**相册索引**：同一设备、卡、目录和不区分大小写的主名构成分组候选。只有恰好一张 JPEG 和一张 NEF，且拍摄时间解析到同一秒才成组。其他情况分开展示。未筛选时组显示 JPEG 缩略图，下载对话框默认 JPEG，可改为 NEF 或两者。格式筛选生效时先过滤实际文件再分组，默认选中筛选后可见的格式，禁止自动勾选隐藏文件。删除时必须明示逐文件选择，组选择不能隐式展开删除。首屏未索引完先展示已知条目并提示扫描中，完成后稳定排序，使用对象键保持滚动锚点。每页可见项以外预取上限 12 张。切换筛选保留选择集合与可见结果的交集。

**传输的原子性**：

1. 去重键用长度前缀编码各字段，再计算 SHA-256，避免拼接歧义。字段包括源指纹、输出类型、参数版本和目的目录。Room 使用可空 activeKey 唯一索引，等待、暂停和执行期间保留，终态置 null。历史结果必须按第 4.11 节同时核对源和目标，仅凭元数据或本地摘要不足以证明相机内容未变。
2. 以数据库事务认领第一条 Queued 记录，条件更新为 Resolving 并要求受影响行数为一。事务外核对 epoch、卡和对象，准备唯一临时目标，立即持久化 URI，再开始复制。进度以单调时钟节流，不能每个数据块写数据库。
3. 复制后关闭流、核对完整性，再持久化 Publishing 和计划发布的 URI。MediaStore 通过同一 URI 清除 pending。SAF 如重命名后 URI 会改变，先记录父目录、唯一临时名和计划文件名，再保存返回 URI。压缩任务分别记录源字节和产物字节，不能拿压缩后长度与原始 JPEG 对比。
4. 恢复时按第 4.11 节区分待发布、仍隐藏、已公开与无法确认。未知归属、无权限或同名冲突留给使用者确认，绝不清理非本任务文件。模拟注入每个状态写入前后崩溃，断言最终至多一份已发布文件。

**高级拍摄实现约定**：

- 倒计时、间隔和定时共用 ShotCoordinator，使用 Mutex 与唯一 runId。第 i 个计划点为起点加 i 倍间隔，错过的点记 skipped，不集中补拍。定时遇到不存在或重复的本地时间要求用户重新确认。断开、用户停止、退后台用同一路径取消 job 并释放资源。
- 声控使用 16 kHz 单声道 PCM16，20 ms 一帧。先采 1 秒背景 RMS 中位数，阈值取背景加 12 dB 与 -45 dBFS 中较高者。连续两帧超过阈值触发一次，冷却 3 秒且低于阈值 6 dB 持续 300 ms 后重新布防。信号持续过强提示重新校准。FakeAudio 输入静音、单脉冲、持续音和两次拍手场景。
- 延时使用 AVC Surface 输入，默认 1920×1080、10 fps、8 Mbps、关键帧间隔 1 秒。检查编码器尺寸与速率，不支持时试 1280×720、4 Mbps。通过 EGL 绘制经方向校正并留边的一帧，eglPresentationTimeANDROID 设置 i×1,000,000,000/fps 纳秒，再交换缓冲并排空编码器。收到输出格式变化后创建并启动复用轨道，跳过 codec config 数据。末帧后 signalEndOfInputStream，排空至 EOS 再关闭并发布。失败或取消不发布半成品。
- 星轨固定每次一张输入和一幅输出累积图，按 256 行块读取，逐通道取 max，禁止把多张原图同时解码入堆。先统一方向和尺寸，再按第 4.9 节内存上限确定输出大小。测试用两张相反角落各有一个亮点的黑图，结果保留两个亮点。

**固定模拟数据**：mock 默认场景生成 2000 个对象，含 600 对 JPEG/NEF、600 张独立 JPEG、100 个视频、100 个独立 NEF。应得到 1400 个显示组，筛选分别为 1200、700、100 个原始对象。元数据按固定种子生成，图像延迟合成，模拟下载必须生成可辨识的测试文件，不把任意字节当作真实 NEF。无合法视频或 RAW 样本时用最小 TIFF/JPEG 测试夹具及合成字节流验证解析和传输，明确标记模拟素材，不能声称验证完整 NEF 解码或视频播放。额外场景通过 test fixture 参数注入空卡、同名不同目录、只读属性、传到 50% 断开、低空间、拍摄响应丢失，真实变体不包含场景切换逻辑。

### 4.11 跨模块状态、恢复和降级

#### A. 会话边界与安全删除

- **重连对象**：ConnectionIntent 是用户点击连接后存活在进程里的意图，epoch 每次成功打开后端都不同。主动断开、切换目标或进程死亡均取消旧意图及定时器。仅对意外中断且目标可确认的会话按 1、2、4 秒各重试一次。USB 已拔出时等待同设备重新枚举，不循环弹权限框。Wi-Fi 变更后先确认网络和机身身份，不能只靠网关 IP。拒绝权限、目标不一致、协议不支持或 200F 不进入重试循环。
- **旧引用**：同一 epoch 内使用 ObjectRef。当 epoch 更换时，清空实时能力、旧缩略图请求、删除令牌与待发送控制命令。只恢复有可靠源身份且唯一匹配的读取任务。连同一台机身不能证明卡没变，卷标和 storageId 也不能单独证明。无法唯一确认就展示候选并等待用户重新选择。无法确认设备时不自动继承评分或下载状态。已完成历史仍可按本地 URI 打开。
- **删除的两个动作**：应用从详情发起时，若处于 MTP 模式先切至控制会话，再用新 epoch 重新打开详情并展示待删对象。重新匹配失败必须回到相册让用户重选。第一步逐文件勾选实际对象并点击“删除所选”，第二步核对目录、格式、大小、数量与不可恢复警告，点击“确认永久删除”。第二步前不得发送删除命令。任一步退出、应用退后台、重建确认 UI、卡或会话变化都取消确认。确认快照有效 60 秒，仅在最后点击时生成每个对象的一次性令牌。
- **执行删除**：如仍在拍摄、存在该对象的活动下载或文件写保护，禁止开始。开始后阻止并发更改。每项先重新读取对象核对，消费对应令牌再发命令，不接受通配符或目录。成功响应后重查原句柄和目录才移出当前列表。超时、身份变化或结果未知立即停止整个批次，销毁剩余令牌，分别列出已确认删除、未执行、明确失败和待核对。不得自动重发，不删除已下载文件。
- **遥控结果**：收到 Accepted 只表示命令已接收。若拍前后差集只有一个唯一新组且身份匹配，可确认并回看。若多个候选、连拍、回看失败或事件顺序相反，不强行归因。已确认拍摄但缩略图失败只提示“已拍摄，预览不可用”。无法确认是否已拍摄时终止计划、释放麦克风、阻止补拍。拍摄请求发出后点停止仅阻止下一次请求，不承诺撤销当前曝光。

#### B. 数据库、校验和文件恢复

数据库 v1 每个任务使用 taskId 主键，另存 batchId、orderIndex、attempt、sourceIdentity、outputRecipeHash、activeKey、phase、sourceSize、outputSize、streamHash、outputHash、verificationLevel、临时及计划目标、updatedAt。用索引 (phase, batchId, orderIndex) 和唯一可空 activeKey。activeKey 只解决同时入队冲突。缺少持久身份时在键中使用 epoch、storageId 和 handle，不能把多个缺失身份都映射为同一键。创建新尝试前递增 attempt，忽略旧 attempt 的迟到回调。每次尝试内进度不倒退，文件从头重试时重置并标出次数。

| 校验层次 | 通过规则 | UI 与去重 |
|---|---|---|
| 传输完整 | 原始协议有成功响应、数据阶段完整，可信长度全都与已收字节相等。MTP 必须 importFile 成功并匹配可用可靠长度。原件至少有一种可靠长度依据，否则 NeedsReview | 超长、截断、错误响应或不一致明确失败，不能发布。不要把 0xffffffff 当作可信长度 |
| 写入一致 | 自定义通道一边接收一边计算传输流 SHA-256，写完关闭后回读比对。MTP 直接导入仅有长度与输出摘要时不冒充源哈希 | 分别显示“传输流与保存文件一致”或“已核对长度”。压缩任务另存原始输入摘要与输出摘要，不能直接比较二者 |
| 历史自动去重 | 候选必须满足同一来源、目录、输出类型与配方，当前目标回读与历史 outputHash 匹配。还须有可信的源内容证据 | 若无可靠源摘要，先把本次源读取到暂存区计算摘要，与历史已确认的源摘要比较。完全相同才丢弃新暂存并记 Skipped。只节省重复落盘，可能仍传输一遍。同名同大小同时间无法证明内容相同，缺证据则另存并加序号。历史原片若只有输出摘要，仍可与本次已完整读取的源摘要比较。压缩副本不能拿输出摘要代替历史源摘要 |

**写入前后顺序**：在数据库先记录 taskId、目录和含 UUID 的临时名再创建对象，拿到 URI 立即补写。仅能清理确认属于当前任务的临时对象。SAF 目录不支持可靠临时重命名时先在私有区完成校验，再用新文档复制并回读。禁止打开同名已有文档写入。遇到已创建却未记入 URI 的崩溃窗口，查不到唯一归属就进入 NeedsReview，不自动删除或重复创建。若发布已开始，取消请求先完成归属核对，不删除已公开文件。

| 持久状态 | 进程重启或重新进入页面的唯一恢复动作 |
|---|---|
| Queued、Resolving、Copying | 不后台唤醒相机。未完成源读取转 WaitingDevice，保留顺序。清理经确认的未完成临时输出，用户恢复后重新核对来源，从零开始 |
| Verifying | 已持久化读取成功、完整长度及校验依据时重新校验暂存文件，否则按未完成源读取处理 |
| Publishing | 已公开且摘要一致则补记 Done。仍是本任务的隐藏对象时继续同一 URI 的发布。目标不明、重复候选或内容变化则 NeedsReview。禁止盲目重新创建 |
| WaitingPermission、WaitingDevice、Paused、NeedsReview | 维持等待。明确授权、恢复用户意图或手动核对后才能离开。NeedsReview 显示原因和安全选项，不能标成功。无法确认的对象保留不动 |
| Done、Skipped、Failed、Cancelled | 终态释放 activeKey。Failed 的重试创建新 attempt，重新争取唯一键。已完成文件后来被移走仅显示“本地不可用”，不自动重下 |

**队列控制**：批次暂停写入数据库，当前文件继续到终态或等待状态，后续未开始任务转 Paused。取消单项立即停止排队，正在写时停止接收或等阻塞导入返回后丢弃本任务未发布残件。取消批次不动已完成文件。用户主动断开后不自动恢复。进程仍在、意图有效的短暂断线可按 A 自动重连，只恢复用户没有暂停且已确认来源的读取。全局缺空间转 Paused 并记录 NoSpace，输出授权丢失转 WaitingPermission。另用批次 pauseRequested 保存用户暂停意图，恢复权限或重新连接后先检查该字段，单文件损坏只影响该项。通知操作使用不可变 PendingIntent，按 batchId、taskId 和 attempt 检查是否仍有效。

#### C. 导入、缓存与导出

- 用 ACTION_OPEN_DOCUMENT 选单张或多张，导入用读取授权，目录用 ACTION_OPEN_DOCUMENT_TREE。只持久化系统实际授予的权限。提供方不支持时显示“本次可用”，私有暂存后再处理，不能承诺重启可重新打开。使用 ContentResolver，不从 content URI 猜路径。选择器被取消不创建空任务。应用不主动上传，仅支持本地可访问素材，系统提供方需要联网时显示不可用。
- 索引优先读取 ObjectInfo。相机没有暴露完整 EXIF 时，仅用户点开详细信息或高清预览并确认下载量后临时获取原件。当前缓存有同一对象的已校验原件可直接复用。临时原件与缩略图分区，前者不进入手机相册，最后一个查看者退出后释放，低空间时取消高清读取且保留缩略图。不可在退后台后自动下载整卡。
- 7.12 只提取可读取的最大内嵌 JPEG，直接保存时保留提取出的字节，明确显示宽高。任一边小于 1024 像素时先提示低分辨率。进入调色时以内嵌图为只读输入，优先采用其有效方向，否则采用外层 NEF 方向，只应用一次。没有预览仅允许原片下载。常规编辑输入为 JPEG 和可提取预览的 NEF，其余类型显示明确原因。
- 配方默认 EV=0（−3 至 +3）、t/m/s/h=0、b=0、k=q=1、各 HSL 偏移=0、单位曲线、无 LUT、全幅裁剪和零旋转。滑动手势结束才入撤销栈，保留最近 30 次，撤销不更改已保存预设。内置风格和 LUT 只作用在手动结果之后。预览和导出一次只调度一个全尺寸任务，取消旧预览。批量导出使用持久化输入列表、配方快照及逐项状态，仅用户主动继续才恢复未完成项。
- 源文件名去扩展后分别追加 _small、_preview、_edit、_trail、_timelapse 和正确扩展名，冲突依次追加 _2、_3。重编码的 JPEG 仅写正常方向、尺寸和来源可用的拍摄时间、机身、镜头及曝光参数。先写完 EXIF 再计算最终摘要。视频输出 Movies/Z30，图片输出 Pictures/Z30，用户自选目录优先。编辑和合成与下载共用安全发布器，但无需连接相机。退后台时暂停本地批量队列，不把离线计算伪装成相机连接服务。

## 5. 逐项实现和验收

每行是独立的功能目标。界面归属按第 2.9 节核对，手势和按钮实现遵循第 2.2–2.8 节。第三列是后续运行验收标准，当前 AI 只需为其实现代码和相应测试用例。涉及硬件的实际结果统一待测，未来再记录固件、连接方式、相机模式、返回码和替代路径。

### 01 相机连接（5）

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 1.1 | Wi-Fi 直连，按第 4.3 节绑定相机网络 | 蜂窝数据开启、相机热点无互联网时仍能列卡并下载样本。断网显示恢复操作 |
| 1.2 | USB 直连，按第 4.2 节管理授权及拔插 | 拒绝授权不崩溃，重新授权后能浏览并下载，拔线释放会话 |
| 1.5 | 自动重连，按有限退避策略重新探测 | 短暂断线恢复，同一对象重新匹配。用户点断开后不再连接 |
| 1.6 | 从设备信息、BatteryLevel 和存储信息显示状态 | 与机身核对，未知项显示“不可用”，不能显示成零电量或零空间 |
| 1.7 | 保存设备摘要、上次连接方式和必要的本机发起端 GUID | 重启可识别同一台相机，仍需系统授权，不保存热点明文密码 |

### 02 相册与选片（12）

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 2.1 | 按拍摄时间倒序，LazyVerticalStaggeredGrid 按比例布局。先取句柄再每批约 40 条元数据，优先可见项 | 2000 条模拟记录可滚动，未读取全卡原片就出现首屏，快速滚动无串图 |
| 2.2 | 全屏左右翻页，双击及双指缩放，放大时优先拖动画面 | 正确应用 EXIF 方向，缩回后可翻页，返回保持列表位置 |
| 2.3 | 点高清才取较大预览或临时原件，分区解码 JPEG。NEF 仅用可用预览 | 能看局部细节，显示实际像素。只有缩略图时明确提示 |
| 2.4 | 长按多选、全选、反选按当前筛选集合计算 | 切换筛选时不悄悄包含隐藏文件，提交前显示展开后的文件数 |
| 2.5 | 优先拍摄本地日期，其次相机对象时间，缺失单列 | 跨午夜分组正确，无时区数据不强制转 UTC |
| 2.6 | 按对象格式与扩展名筛选 JPEG、NEF、视频 | 混合卡中各类计数正确，取消筛选后恢复 |
| 2.7 | 对象元数据优先，必要时按需读取 EXIF | 显示光圈、快门、ISO、焦距、镜头和拍摄时间，缺失值用横线 |
| 2.8 | 收藏、0–5 星本地存储，0 表示未评分 | 重启后保留，未写入相机。换卡遇到身份冲突不串评分 |
| 2.9 | 选两张照片并排或上下对比，按归一化坐标同步缩放 | 不同尺寸和方向可对齐查看，退出后回到原位置 |
| 2.10 | 同卡、同目录、同文件主名且时间一致的 JPEG 与 NEF 成组，歧义保留分开 | 显示双格式标记，可单独下载或两者都选。不同目录同名不合并 |
| 2.11 | 详情更多菜单逐文件删除。先显示文件名、格式、数量和不可恢复提示，再独立确认。执行前重新读取对象身份 | 取消零命令，断线或身份变化使确认失效。仅对确认对象逐个发送删除，禁用通配符，刷新核对，报告部分失败。只用可丢弃样本实测 |
| 2.12 | 缓存键含持久指纹、预览级别和方向，取消离屏请求 | 二次打开命中缓存，换卡和句柄复用不返回旧图 |

### 03 文件传输（12）

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 3.1 | JPEG 原图按二进制复制 | 与读卡器原件 SHA-256 一致，EXIF 保留 |
| 3.2 | NEF 原样复制，保持扩展名 | 原件哈希相同，桌面 RAW 软件可打开 |
| 3.3 | 视频流式写入，避免 Int 长度溢出 | 可播放、拖动至末尾并核对哈希。单测覆盖 4 GiB 边界，实机未测大文件须注明 |
| 3.4 | 按选择快照生成持久队列，单文件失败继续下一项，设备断开则整体等待 | 混合 30 个任务，完成、跳过、失败总数与输入一致 |
| 3.5 | 每约 250 ms 更新已写字节，近 5 秒均速估算剩余时间 | 同一次尝试进度不倒退，未知总长或速度时显示未知，校验和发布完才显示完成 |
| 3.6 | 暂停请求设置 stopAfterCurrent，继续从下一文件开始 | 暂停期间不启动新文件。中断残件从零重传，界面文案为“当前文件完成后暂停” |
| 3.8 | 源与目标均按第 4.11 节验证，输出类型、参数及目录相同才跳过 | 删除本地文件后能重新下载，同名不同内容不误跳，身份不可靠时不自动跳过 |
| 3.9 | 按第 4.4 节用前台服务持有传输任务并更新通知 | 切应用和锁屏测试可继续或明确报告系统中断，返回页面无重复队列 |
| 3.11 | 目录选择后验证创建、写入及持久授权 | 重启仍可写，撤销权限后进入等待授权，不静默改存别处 |
| 3.12 | JPEG 另存压缩副本，默认长边 2048、质量 85，不放大。始终先取 JPEG 原件到私有临时区，再生成压缩副本 | 标明“本地压缩，不节省相机传输流量”，尺寸正确，原件不变。NEF 和视频禁用该选项 |
| 3.13 | 记录时间、结果、字节、输出 URI、错误和重试次数 | 重启可见，失败可单独重试，完成的可编辑照片可进入调色 |
| 3.14 | 按第 4.4 节校验，区分传输结果、长度与摘要的证据级别 | 注入截断和写入损坏，校验可检测的错误不发布、不记成功。长度未知时如实标记 |

### 04 遥控拍摄（9）

先读取支持的操作、属性及 GetDevicePropDesc 的读写标志、枚举或范围。文件和属性优先标准 PTP。拍摄按第 4.7 节先选已声明的 0x9207，否则才考虑标准 0x100E。每个厂商命令需要来源、适用模式、参数编码与预期响应。真机证据以后补充。禁止猜测操作码。切换模式后重新探测，操作结果以相机回读为准。没有实时预览。

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 4.1 | 单击互斥，记录拍前句柄和时间，发一次受支持的拍摄请求，等待事件或有限轮询 | 单张释放模式下单击一次产生一次曝光，任何模式每次点击至多发送一个拍摄命令，RAW+JPEG 视为一组。响应丢失提示核查相机，不重复下令 |
| 4.4 | 调用独立 AF 操作，检查镜头及机身模式 | 可用时相机执行对焦。只支持随快门 AF 时明确注明独立 AF 不支持，不用拍照模拟 |
| 4.5 | ISO 使用设备返回的枚举，区分自动 ISO | 选择可用值后机身与回读一致，自动模式限制有说明 |
| 4.6 | 光圈随镜头、焦距和曝光模式刷新 | 可写模式改变一档并读回，只读模式禁用 |
| 4.7 | 快门用原始编码映射至秒或分数显示，排除 B/T 特殊档 | 常用分数与整秒往返显示无误，机身一致 |
| 4.8 | 曝光补偿按设备步长、符号和单位转换 | 负、零、正值均正确，禁用越界输入 |
| 4.9 | 白平衡枚举，只有设备提供可写色温时显示 Kelvin | 自动及一个可用预设可切换并回读 |
| 4.12 | 订阅 ObjectAdded 或对比拍前后句柄，优先读取本次 JPEG 缩略图 | 显示正确新照片。多候选不确定时提示选择，无自动原片下载 |
| 4.13 | 保存具名参数集，应用前重新校验每项，逐个写入并回读 | 显示成功、跳过、失败项，部分失败不显示全部成功，不能触发快门 |

### 06 高级拍摄工具（6）

所有快门工具复用功能 4.1 的单次拍摄流程，要求用户明确启动、页面在前台、保持屏幕常亮。时间间隔用单调时钟，定时目标使用本地日期时间。断连、切后台、权限撤销、相机忙超时均停止并提示。不同任务不可并行，旋转屏幕不重复启动。延时和星轨从本地已下载或用户选取的 JPEG 序列生成，不依赖自动传图。

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 6.1 | 正整数秒倒计时，有取消按钮 | 到零发一次请求，取消后零请求 |
| 6.2 | 设置间隔与计划次数，以起点加序号计算目标时间。上次未结束跳过该时间点并记录 | 5 个计划点无重入，显示已拍、跳过、失败。停止后无追加指令 |
| 6.3 | 按拍摄时间排序，可预览顺序。统一方向、等比留边，逐帧输入 MediaCodec AVC 编码器，用 MediaMuxer 输出无声 MP4 | 30 张以 10 fps 合成约 3 秒视频，帧顺序正确。默认 1080p，编码器不支持时降至 720p |
| 6.7 | 要求同机位、尺寸和方向。按块将各帧 RGB 通道最大值累积，另存 JPEG | 合成亮轨连续，维度不符提示。处理多张时内存不随张数线性增长 |
| 6.8 | 前台指定未来时间，显示倒计时和取消。系统时间变化重新确认 | 到时只拍一次，过期不补拍，不申请精确闹钟权限 |
| 6.9 | AudioRecord 本地识别声音强度，校准环境底噪、阈值和冷却时间，默认 3 秒，不保存录音 | 拍手触发，持续声音不会连拍，拒绝权限不影响其他功能。页面说明为声音触发，不做语音识别 |

### 07 照片调色与编辑（13）

使用不可变 EditRecipe 记录归一化裁剪框、旋转、调色参数、曲线点、LUT 引用及强度，持久化 JSON。原件只读。固定顺序为 EXIF 定向 → 旋转裁剪 → 白平衡 → 曝光和明暗 → 亮度、对比度与饱和度 → HSL → 曲线 → 风格或 LUT 混合 → 输出。首版统一 sRGB，明暗计算在线性空间，HSL 与显示型 LUT 在 sRGB 空间。预览最长边约 1600，取消过期渲染结果。全尺寸导出按第 4.9 节使用相同数学逻辑、分区解码和单目标位图编码。若无法全尺寸输出，先请用户选择较小尺寸，不能静默降分辨率。输出 JPEG 默认质量 95，方向已烘焙则写正常方向，更新尺寸，不复制旧缩略图。

| 编号 | 功能与实现 | 通过条件 |
|---|---|---|
| 7.1 | 亮度、对比度、饱和度滑杆，初值中性，双击归零 | 全部中性时编码前与定向原图一致，滑动只显示最新结果 |
| 7.2 | 使用连续亮度权重分别调节高光和阴影 | 灰阶测试图无明显断层，暗部与亮部可分别调整 |
| 7.3 | 色温、色调调整通道增益，JPEG 用相对值 | 灰卡向冷暖和绿品红方向变化正确，可复位 |
| 7.4 | 自由、原比例、1:1、4:3、16:9 裁剪，90° 旋转 | 8 种 EXIF 方向样本预览与导出范围一致，不出现二次旋转 |
| 7.5 | 内置自制黑白、暖色、复古三组参数配方 | 离线可用，切换不叠加前一滤镜，保留基础手动调节 |
| 7.6 | 导入文本 .cube，支持三维 LUT、注释、TITLE、DOMAIN_MIN/MAX，红通道索引最快，三线性插值 | 恒等 LUT 无色偏，通道交换样本正确。限制 2–65 阶和文件大小 32 MiB，拒绝非有限值、非法域、行数不符和一维 LUT |
| 7.7 | 强度 0–100%，混合滤镜前后像素 | 0% 不变，100% 完整应用，50% 中间混合 |
| 7.8 | 将同一不可变配方逐张处理，默认不复制裁剪，用户可选择同步几何操作 | 20 张混合方向照片可取消，单张损坏不影响后续，重试只生成失败项 |
| 7.9 | 保存、重命名、应用个人配方。LUT 复制到应用私有区并按摘要引用 | 重启仍可用，移除原导入文件不影响已存预设。缺资源时不静默替换 |
| 7.10 | 按住显示同几何构图的未调色图，松开或取消触摸恢复 | 不改变配方和撤销历史，缩放位置不跳动 |
| 7.12 | 使用 ExifInterface 可用预览或受边界检查的 TIFF/IFD 解析器提取最大可读取内嵌 JPEG，验证偏移、长度和图像头 | 展示实际分辨率，输出能打开，NEF 不变。仅有小图时先提示，无可用预览时明确失败 |
| 7.13 | 按颜色区间调整色相、饱和度和明度，区间边界平滑混合 | 色相跨越 0° 无断层，调整红色不明显影响纯蓝色和中性灰 |
| 7.14 | 总曲线及 R/G/B 分通道，横坐标单调，生成查找表，输出限幅 | 对角线为恒等，单通道调整不影响其他通道，删除控制点和重置有效 |

## 6. 测试矩阵与交付判定

### 6.1 不依赖真机的回归

测试资源使用自行生成或获授权的样本。使用固定时钟、可控随机种子。src/test 用 TestPort，src/testMock 可额外验证 FakeCameraPort。模拟相册默认 2000 个媒体对象，目录不计入 2000。空卡、损坏图片、同名不同内容、缺失日期和无缩略图是独立场景，不能改动默认计数断言。模拟大文件用生成式流，不将数 GiB 数据放入仓库。

| 套件 | 最少测试 |
|---|---|
| 协议 | USB/PTP-IP 编解码固定字节向量，任意拆包、粘包、错误长度、未知事件、响应错序、事务错配、接收途中断线、旧会话回调。异常输入不按声明长度无限分配 |
| 目录与身份 | 同名不同目录、格式分组、卡更换、handle 复用、评分持久性、无稳定卡标识。身份不确定不能自动删除或跳过 |
| 队列 | 同任务重复提交、两个不同导出配方、撤销授权、写满、截断、发布后写数据库前进程退出、断线、暂停和取消。不得覆盖已有用户文件 |
| 控制 | 虚拟时间驱动定时器，模拟快门已执行但响应丢失，断言只发一次。连续点击、屏幕旋转和恢复进程不得再次发送 |
| 图像 | 灰阶、标准色块、恒等 LUT、EXIF 方向、异常 NEF、预览导出对比、中性配方、批量内存压力。编码前恒等路径每通道误差目标不超过 1/255 |
| UI | 拒绝授权、无卡、断开、选择分组、下载完成进入编辑、导出取消、只读属性、删除取消。断言底部仅四项且无已删模块 |

#### 6.1.1 必写的跨模块回归用例

| 用例 | 操作与断言 | 运行位置 |
|---|---|---|
| R01 | 初始化标准目录，断言 2000 个文件、1400 组，JPEG/NEF/视频各 1200/700/100。只筛选 NEF 时下载确认不能默认勾回 JPEG | testMock |
| R02 | MTP 页进入删除，后端切换时复用句柄但替换文件。强制重选。确认页到期、旋转、断开、取消各自断言零删除包 | test |
| R03 | MTP 无厂商控制能力，切换原始 USB 失败。重开只读会话，旧请求不生效，控制显示原因，仍可浏览 | testReal 注入端口 |
| R04 | 先发 9207，再模拟超时和迟到的成功事件，确认没有第二条 9207 或 100E。换卡后同句柄旧事件不触发回看 | test |
| R05 | 两个任务源元数据相同但内容不同，不得跳过。目标已改、身份不可信或校验信息不足也不得自动跳过 | test |
| R06 | 在创建、登记 URI、完成复制、校验、公开和标记 Done 之间分别模拟进程死亡。断言不会重复公开、覆盖或删除已公开对象 | test |
| R07 | 同一个批次触发暂停、撤权和迟到的旧通知。重新授权后暂停意图仍生效，旧 attempt 不得取消新任务 | test |
| R08 | 启动无相机 mock → 连接 → 选 JPEG → 下载 → 调色 → 导出。核对原图未改、导航恢复和新 URI | androidTestMock，CI 只编译 |
| R09 | 拒绝麦克风和通知、锁屏、不可定位的 SAF 提供方、GPU 初始化失败、Wi-Fi 热点无互联网 | 拒绝与退路用假实现做 JVM 测试，真实系统行为留待手机 |
| R10 | 预览和导出采用同一裁剪、方向及配方，叠加 LUT 后按住看原图再松开。转屏不重做导出 | test 的纯计算断言和 androidTestMock 的 UI 断言 |

**CI 成功后的证据范围**：双变体能编译、两套 JVM 测试实际有通过用例、Lint 无阻断、模拟仪器测试源码可编译、Room schema 有输出、调试包不含指定旧 JNI 库。不会执行仪器测试，也不验证 USB、Wi-Fi、系统权限、GL 驱动、前台服务保活或相机命令。

### 6.2 当前源码交付检查

- 逐号对照 57 项功能，沿第 2.9 节从根页走查 24 个界面编号及 U01–U08 测试源码，确认界面事件、业务逻辑、适配器和错误分支有对应代码。确认 mock 和 real 的源集隔离，真实入口不引用模拟数据。
- 只做文本与静态核对，包括包名、资源 ID、依赖别名、Manifest 组件、权限、工作流缩进、任务名和产物路径。无需执行编译或测试。不要创建虚假的 APK、测试结果、工作流链接或验证报告。
- 在交付回复中列出代码位置、已编写的测试、已知缺口和 CI 配置。区分代码状态（已编写、部分实现、未实现）、Actions 结果（未验证、通过、失败）和设备结果（待测、通过、失败、不支持）。只在看到相应证据后更新后两项。无需另写报告文件。

### 6.3 未来真机操作脚本（当前不执行，不阻塞源码交付）

以下各条供以后持有设备的测试者使用，不属于接手 AI 的任务。

1. 登记手机、Android API、芯片与内存、Z30 固件、镜头、曝光模式、卡类型、线材和 App 构建号。使用已备份的测试卡，放入 JPEG、NEF、RAW+JPEG 和视频。先用读卡器计算独立 SHA-256。确认电量和剩余空间。
2. USB 和 Wi-Fi 各自冷连接三次，核对电量、文件数、首屏耗时和缩略图。独立测试两条链路，不同时开启。测试中关闭相机、拔线或离开热点，确认不会出现串设备、假成功和错误重试。
3. 下载原片、视频和混合批次，独立核对 SHA-256。测试重名、下载中锁屏、切后台、停止恢复、自选目录撤权和存储不足。记录平均速率、最大文件和实际失败原因。不对未测试的文件大小做承诺。
4. 在机身允许的模式下逐项核对 04。每次只改一个参数，回读后恢复原值。按一次快门确认只拍一次。检查 06 的取消、时间漂移、相机忙、程序切后台与麦克风释放。
5. 仅在测试者明确操作下，用独立可丢弃样本验收 2.11。先取消，再模拟断连使确认失效，最后确认单个 JPEG 删除。核对其他文件及配对 NEF 仍在。未获测试条件时标为待验证。
6. 对同一组已下载文件测试 07、6.3、6.7。检查原文件哈希、输出像素、方向、时长、帧序、异常提示。仅有同签名且 versionCode 递增的包时才测保留数据升级，否则记录未具备条件。禁止通过卸载丢失数据来模拟升级。

以后实测时每台设备按以下模板填写，每项按适用链路拆行。纯本地功能在目标手机上验证后才标真机通过。

~~~text
构建号 | 日期 | 手机/API | Z30 固件 | 镜头/模式 | USB、Wi-Fi 或本地
功能编号 | 操作与样本 | 预期 | 实际 | 结果状态 | 脱敏证据 | 下一步
~~~

记录至少包括首屏可交互时间、100 张缩略图耗时、批量下载速率、编辑大图内存峰值和异常次数。将性能瓶颈区分为相机、链路、解码或界面。所有测试均不得上传用户素材。对超出范围或硬件不支持的需求，不通过伪造数据、隐藏失败或偷偷新增功能来完成验收。

## 7. 资料与交接

以下链接用于核实接口、权限和设备菜单。尼康手册描述 SnapBridge 的官方流程，不能单独证明第三方 PTP/IP 兼容性。四个仓库的版本、采用决定和边界已记录于第 3.4 节，正常编码不依赖再次访问仓库。

- [Nikon Z30 智能设备连接步骤](https://onlinemanual.nikonimglib.com/z30/en/10-03.html) · [Z30 机身连接菜单](https://onlinemanual.nikonimglib.com/z30/en/09-06-26.html)
- [Nikon 官方 SDK 及命令资料申请](https://sdk.nikonimaging.com/apply/) · [libgphoto2 PTP 定义](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptp.h) · [PTP/IP 参考实现](https://github.com/gphoto/libgphoto2/blob/7119a5004f529420bf52496890b0bb3ab3cb072f/camlibs/ptp2/ptpip.c)
- [Room 编译器和 schema 输出](https://developer.android.com/jetpack/androidx/releases/room) · [Android 16 窗口与系统栏](https://developer.android.com/about/versions/16/behavior-changes-16) · [MTP 设备身份字段](https://developer.android.com/reference/android/mtp/MtpDeviceInfo)
- [Android USB Host](https://developer.android.com/develop/connectivity/usb/host) · [MtpDevice](https://developer.android.com/reference/android/mtp/MtpDevice) · [指定 Network](https://developer.android.com/reference/android/net/Network)
- [前台服务类型与前置条件](https://developer.android.com/develop/background-work/services/fgs/service-types) · [共享媒体](https://developer.android.com/training/data-storage/shared/media) · [文档和目录授权](https://developer.android.com/training/data-storage/shared/documents-files)
- [Android 16 SDK 配置](https://developer.android.com/about/versions/16/setup-sdk) · [AGP 8.10 兼容表](https://developer.android.com/build/releases/agp-8-10-0-release-notes) · [ExifInterface](https://developer.android.com/reference/androidx/exifinterface/media/ExifInterface) · [MediaCodec](https://developer.android.com/reference/android/media/MediaCodec)

- GitHub Actions 参考：[Checkout](https://github.com/actions/checkout)、[Setup Java](https://github.com/actions/setup-java)、[Setup Gradle](https://github.com/gradle/actions)、[Upload Artifact](https://github.com/actions/upload-artifact)。

### 可直接交给下一个 AI 的开工指令

> 请按本方案开发完整的 Android 工程代码，覆盖原编号的 57 项需求。当前没有 Nikon Z30，也没有 Android 手机。你只负责源码、测试代码、Gradle 配置和 GitHub Actions 工作流。不要本地编译、运行测试、启动模拟器、调用 adb、签名、安装或发布 APK。无需连接 GitHub 或等待 CI。检查当前工程结构后，按第 2.2–2.9 节逐页实现视觉、布局、手势、弹层和异常反馈，交付 24 个界面编号所对应的页面或状态、8 组界面测试代码及固定预览。按第 3.4–3.6 节的已定分工和第 4.5–4.11 节的协议、测试向量及算法直接编码，不要再次调研四个外部仓库或另写实施计划。按 M0 至 M6 连续推进，不要在完成原型或模拟版后停下。真实 USB 和 Wi-Fi 后端与模拟设备分离，未知厂商命令按第 3.3 节处理。所有编译（含模拟仪器测试 APK）、JVM 测试、Lint、调试 APK 打包和归档交给 GitHub Actions。设备验收以后再做。完成静态核对后交付代码，简述实现范围、未完成项和待验证事项。不要声称未实际发生的构建或测试已通过。
