# Ember FC v1.5.4

- Web 与安卓：修复裕兴调制解调器开启后「看图拼词」等场景的鼠标输入失效。共享端口支持固件的两种鼠标时钟，并区分串口数据与来电握手。
- 安卓：统一横竖屏下拉菜单的向上展开动画。机型、软盘、打印机和扩展槽菜单支持整行点选。
- Web：统一下拉菜单样式，整理渲染区选项布局，并修复部分浏览器和输入法环境中右 Shift 无法识别的问题。
- Web 与安卓：使用实体键盘时，打开屏幕键盘栏只显示快捷键，系统输入法可按需呼出。
- 安卓：新增保存当前画面，优化渲染面板与本地 ROM 选项。

发布附件为 `ember-web.zip` 和 `ember-android.apk`。

# Ember FC v1.5.3

## 稳定性与缺陷修复

- **安卓 3D 电视黑屏（release 混淆后）**：R8 把 `GlProgram` 的 companion 静态方法
  （`loadFromAssets` / `compile` / `ensureFragmentPrecision`）当作未用代码裁掉，
  而 `TvRenderer` 仍按名字调用，7 个着色器一个都装不上，`TvRenderer.init()` 失败
  → 3D 电视黑屏。`proguard-rules.pro` 补 `GlProgram` / `GlProgram$Companion` /
  `TvRenderer` 的 keep。
- **安卓渲染线程无限重启**：接棒分支（`released && surface.isValid`）未判
  `rendering` / `modeChanged`，且 `runningMode` 置空后「模式不同」恒真 → 主动喊停
  也再起新线程，死循环刷屏。补判据后恢复正常。
- **安卓 3D 看门狗抢跑**：400ms 兜底看门狗不检查 `rebuilding`，会与已在进行的
  重建抢线程；改为检查 `rebuilding`，兜底先复位再起线程。
- **打印进纸器动效停不下来（裕兴老版 WPS / 小霸王 WPS）**：这两种 ROM 换页不发
  `FF`，只靠空闲超时停在撕纸位，此时 `hasContent` 仍为 1，动效永不停。判据改为
  `hasContent && !pageSaved()`（「已停在撕纸位且其后无新内容」即停），Web 与安卓一致。
- **Web 打印走纸一顿一顿**：走纸推进原在 500ms 的 FPS 分支里且对位移做 10px 量化；
  改为每帧连续推进（14px/s，70px 回绕），与安卓一致。

## 安卓版发布配置与合规

- **release 变体**：启用 R8 混淆 + 资源收缩，新增 `proguard-rules.pro`
  保住 JNI / `MainActivity` / Compose / Kotlin 运行时需要的类与方法名；APK 体积
  约缩小 31%。`allowBackup` 改为 `false`。
- **签名**：新增 `signingConfigs.release`，读 `keystore.properties`（缺则回落 debug
  签名）；`package-apk.py` 默认走 release 变体，`--release` 指正式包，两侧加防呆。
- **Gradle Wrapper**：改用官方源 `services.gradle.org` 并加 `distributionSha256Sum`。
- **许可与声明**：项目整体按 GPL-3.0 分发，新增 `NOTICE` 与 `THIRD_PARTY_NOTICES.md`
  （由 `scripts/gen_third_party_notices.py` 汇总第三方组件许可）；
  清理未使用代码与 import，抽取 `Modifier.skinBorder()`。

## 第三方代码审核整改

- 按第三方全栈审核报告整改（已修 30 项 / 未修 6 项，详见仓库内整改说明）：
  - C API：`ember_save_state` 改 `std::malloc`（与 `ember_free` 配对）、
    新增 `ember_get_create_error()`（创建失败返回 `nullptr`）、
    新增 `ember_send_mouse_ex(..., hasPointer)`（保留原 `ember_send_mouse` 兼容）、
    帧缓冲尺寸注释修正。
  - 输入上限：ROM 8MB / 软盘 3MB / 磁带 50MB，超限直接拒绝并在 `lastError` 说明。
  - 状态解码：`StateReader` 新增 `fillVector<T>`，畸形存档不再预分配。
  - 安卓：`surfaceDestroyed` 不再 `recycle()` 位图（交渲染线程退出自回收）、
    `JniStr` RAII 收 `GetStringUTFChars`、`nativePrinterGetPage` 容量不足不再谎报尺寸、
    `to_vector` 捕获 `bad_alloc`、`TapeExport` 用 `fd.use{}`、`YuxingModem.protocol`
    线程安全、`EglCore` 失败路径统一 `fail()`、`PeripheralPanels` 位图回收与轮询分档。
  - 录像格式 v2：加入 `hasPointer` 显式字段，同时兼容读取 v1（按坐标反推）。
  - 构建：两份 CMake 排除清单合一（`ember-core-sources.cmake`）；
    `env.sh` 去绝对路径（按 `EMBER_EMSDK` / 相对路径解析）；`sourcemap` 默认关闭。

---

# Ember FC v1.5.2

## 输入修复

- **右 Shift 失效（Web）**：部分浏览器 / 输入法按 Shift 时 `e.code` 为空串或
  `Unidentified`，核心收到空键名直接丢弃，表现为右 Shift 按了没用。改为
  `keyCodeOf()`：`e.code` 缺失时按 `e.key === 'Shift'` + `e.location`（1 左 / 2 右）
  推回 `ShiftLeft` / `ShiftRight`。
- **上档符号失效（步步高机型）**：Shift 与字符键同帧按下时固件还没把 Shift 状态写进
  `$5FED`，查表落到小写表（`+` 变 `=`、`*` 变 `8`）。Shift 与主键之间加 40ms（约 2 帧
  @50Hz）间隔，Web（虚拟键盘 `tapCode`）与安卓（`drainKeyQueue`）同步。
- **虚拟键盘大写字母不带 Shift（Web）**：`charToKey` 对大写字母返回 `needShift=false`，
  点键盘大写字母输入的是小写。
- **输入法替换式提交吞字（安卓）**：隐藏输入框原先按长度判新增，输入法 composing /
  自动更正提交「长度不变、内容变了」时会算出空增量（输入 `e` 之后按什么都变 `e`）。
  改为按内容比对（剥公共前缀 / 后缀取新增），覆盖追加、替换、中间插入、重复。
- **BBG 软驱插盘后提示「重试R,放弃F?」**：`StandardFloppyDrive::insertImage` 补
  `changed_ = true`（与上游行为对齐）。

## 体验优化

- **安卓版代码清理**：删除确认无引用的死代码（`SegmentedRow` / `BottomTab` /
  `beveledPanel` / `PanelShadow` 等 8 项）、27 条未使用 import，三处重复的 1dp 渐变
  边框抽成 `Modifier.skinBorder()`；精简过长历史注释。
- **安卓版音效**：`UiSfx` 清理无用的试错分支与过时注释，音色与触发语义保持与 Web 版一致。
- **Web 版色板图标**：`.color-cycle-swatch` 8px → 12px（圆角 2px → 3px）。
- **打印机**：开机 / 复位 1 秒内抑制打印声（对齐安卓 `printerSuppressUntil`）；
  Web 版走纸按时间推进（14px/s，70px 回绕），不再依赖核心恒 0 的 `printerHeadOffset`。
- **关于框**：补 GPL-3.0 授权说明与项目仓库链接（`github.com/ymingbo/ember-fc`），
  移除 QQ 联系项。
- **金手指输入框**：placeholder 简化为「Game Genie 码」。
- **构建脚本**：`build-all.sh` / `build-wasm.sh` 自行加载 `env.sh`（不再依赖调用方先
  source）；依赖安装显式带 `--include=dev`，区分 `development`（装依赖）与
  `production`（构建）。
- **关于框版本串**：正式版显示发布号（如 `1.5.2`），测试版显示
  `1.5.2-test-w{WORK_VERSION}`。

正式发布附件 `ember-web.zip`（Web 版完整包）、`ember-android.apk`（安卓版）。配套服务端组件另行发布。

---

# Ember Web v1.5.1

## 模拟器

- **扩展槽**：新增扩展槽面板，可对每个槽位选择空 / 内置卡 / ROM 卡（`.rom` 文件），
  插拔配置随机器保存；槽位变更需「重启后生效」。配套新增 `ember_reassemble_machine()`
  等绑定接口，插拔卡不热重装。
- **新增机型**：合并上游扩展槽接口链与新增机型族（BT686 FC 模式卡带、PEC-9388 等
  依赖扩展槽的机型）；内置机型列表仍以 `machines.json` 中真实 ROM 条目为准。
- **金手指**：接入共享 C API，面板支持 Game Genie 添加/清空与条目计数（Web 与安卓同形）。
- **SB-2000**：合入上游 DAC 定时器联动 FIFO、PSG 方波扫频、Timer running/period 接口。
- **双手柄**：SB-97、步步高、邦谷支持双手柄输入。
- **机型选择器**：「重启后生效」提示与槽位配置持久化。

## 内建软盘与机型菜单

- 步步高内置磁盘清单重排：删除与「轻轻松松学 DOS V2.0」重复的系统盘 01、与 demo 盘
  重复的系统盘 02，并清理清单外未引用镜像；系统分类统一为
  `bbg-system-03` / `bbg-system-04` + `demo`（demo 内容为真实步步高演示盘）。
- 移除旧 `bbgdos.img` 引用，Web 与安卓内置磁盘清单完全对齐（各 28 条）。
- 小霸王 SB-2000 新增 4 张内置磁盘：**F-BASIC**、**少儿英语**、**唐诗欣赏**（学习）、
  **画笔**（工具）。
- 机型弹出菜单按可用空间动态定位：默认向下，下方不足才向上，内部可滚动，
  横屏时对齐下拉框左边缘。

## 交互与显示

- 网络面板新增复活站入口固定链接；拨号地址框输入保留手动修改值（修复丢字母）。
- 鼠标释放改为单击中键。
- 打印机面板与音效行为对齐（当前页有内容才发声、页结束停声不误响）。
- 磁带机与软驱面板细节按 Web 版还原（卷盘走带、门框内衬比例、指示灯光晕等）。

## 安卓版（ember-android）

- **原生安卓版并入本仓库**（`ember-android/`，Kotlin + Compose 控制面板 + GLES/EGL
  渲染 + 3D 电视离屏着色器）。
- 界面与 Web 版对齐：顶栏、分类控制面板、机型菜单动态弹出、全屏按画面适配（横屏不溢出，
  返回键/点击画面退出全屏）。
- 拟物外设面板：软驱（含读盘灯、盘腔、写保护窗）、磁带机（卷盘/仓门/倒带/循环/录音/导出）、
  打印机（进纸器、A4 预览、保存本页 PNG）、Modem 面板。
- 扩展槽面板、金手指面板、机型选择器与 Web 版同形。
- 内置磁盘清单与 Web 版同步（含 SB-2000 四张新盘、步步高系统盘清单）。

## 瀛海威客户端与联网

- 复活站站址迁移至 `ms.ymingbo.cn:8764`，模拟器同步更新。
- 网络面板入口链接与拨号地址持久化。

正式完整包 `ember-web-1.5.1-full.zip`。配套服务端组件另行发布。

---

# Ember Web v1.5.0

## 裕兴原版客户端联网兼容全量落地

- 邮件收发、论坛发帖与回执、附件双向、留言板、裕兴世界全部栏目在原版客户端内可用。
- 在线软件库：原版「文件库管理」原生下载打通——标准 1.44MB 镜像由服务端转换为「裕兴磁盘映像」格式，原版客户端识别特征码后自主写扇区，多段续传，整盘 SHA-256 校验通过（电子表 2 段、汇编 4 段、跟我学 Windows95 单段实测逐字节一致）。
- 传输期自动快进：写盘期间单次渲染预算内连跑多帧，实测约 6 倍提速（784KB 镜像 13 分钟 → 2 分钟），结束后自动恢复 1x，期间静音。
- 服务端软件库批量上架脚本（走正式管理接口，幂等可重跑），已上架 75 项裕兴软件镜像。

## 协议级修复

- ZMODEM HEX 头 CRC 改为小写（与原版客户端校验一致，修复「文件传送错误」）。
- 串口状态机改为逐字节喂帧（整帧多字节不再触发断链）。
- 原生续传命令正则兼容帧尾 Z，第二段续传恢复。
- Modem 接收派发间隔 1100→550 CPU 周期（上限翻倍，实测校验无损）。
- 拨号重拨残留数据清理、文件库长账号标题截断不再中断请求。

## 网页与复活站

- 网页登录后自助修改口令（重验旧口令，限速防滥用，演示账号不可改）。
- 复活站首页拨号地址改为虚线地址条样式，点击地址即复制。
- 顶栏移除「服务大厅」入口，「管理员模式」改为 ⚙ 图标。
- 写盘前按 A 驱真实状态给出具体原因提示（缺盘/尺寸/内置盘/写保护等逐条精简文案）。

## 模拟器交互

- 鼠标捕获新增「锁定 Esc」开关（渲染面板，默认关闭）：开启后捕获鼠标自动进入
  全屏并锁住 Esc，双击右键退出捕获并回到页面；关闭时行为同旧版。
  说明文案放悬浮提示，渲染面板紧凑化（渲染/色彩下拉共用一行）。
- 移除弃用的浏览器内本地 iHW 仿真服务演示页（public/ihw）。

正式完整包 `ember-web-1.5.0-full.zip`。配套服务端组件另行发布，本包仅包含模拟器前端。
