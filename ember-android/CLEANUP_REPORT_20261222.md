# 安卓端代码清理候选清单（2026-12-22，基线 = v151）

扫描范围：`ember-android/app/src/main/java/com/ymingbo/ember/*.kt`（28 文件，15507 行）
基线：git commit `7bc0d67`，tar 在 `/app/working/archive/baseline-v151-20261222/`

## A 类 — 已确认死代码，建议直接删

| # | 文件 | 行 | 内容 | 判据 |
|---|------|-----|------|------|
| A1 | ControlPanel.kt | 135–180 | `private fun SegmentedRow(...)`（分段选择器，46 行） | 全项目仅声明处 1 次 |
| A2 | MachineChrome.kt | 1086–1122 | `internal fun BottomTab(...)`（37 行） | 全项目仅声明处 1 次 |
| A3 | PeripheralPanels.kt | 153–177 | `private fun PanelButton(...)`（25 行） | 全项目仅声明处 1 次 |
| A4 | MachineChrome.kt | 233–265 | `internal fun Modifier.beveledPanel(...)`（33 行） | 全项目仅声明处 1 次 |
| A5 | MachineChrome.kt | 126 | `val PanelShadow = Color(0x660A0E15)` | 全项目 1 次 |
| A6 | PeripheralPanels.kt | 119 | `private val PanelBg` | 1 次 |
| A7 | PeripheralPanels.kt | 121–125 | `LedOff` / `LedGreen` / `LedRed` / `TextDim` 4 个颜色常量 | 各 1 次 |
| A8 | EmulatorController.kt | 192–199 | `val machineLabel: String` 属性 + 长注释 | 全项目 1 次（注释却说「顶栏副标题用」） |

> 注意 A4 用到 MachineSkin 的 `PanelFaceTop/PanelFaceBottom/PanelBorderTop/PanelBorderSideC`
> 这 4 个常量（各 2 次 = 声明 + beveledPanel 内引用）。删了 beveledPanel 后它们也变 1 次，
> 可一并删（**这条请确认是否要删**，也可能它们属于「保持皮肤常量完整」的意图）。

## B 类 — 未使用 import（纯噪音，安全删）

共 24 条，分布在 8 个文件：

- PeripheralSound.kt: `java.util.concurrent.atomic.AtomicInteger`
- MachineChrome.kt: `drawWithContent`, `IntOffset`, `DpOffset`
- ToastBar.kt: `fillMaxWidth`
- UiSfx.kt: `kotlin.math.abs`
- PeripheralPanels.kt: `Rect`, `wrapContentSize`, `mutableLongStateOf`, `drawWithCache`, `DrawScope`, `FontStyle`
- MainActivity.kt: `border`, `awaitEachGesture`, `awaitFirstDown`, `offset`, `Button`, `RoundedCornerShape`, `clip`, `KeyEventType`, `type`, `PointerEventPass`, `Rect`, `key`
- ControlPanel.kt: `MaterialTheme`
- OnScreenPad.kt: `rememberScrollState`

（`getValue`/`setValue` 不算未使用 —— `by` 委托需要它们。）

## C 类 — 重复代码（建议合并，改动需谨慎）

| # | 位置 | 内容 |
|---|------|------|
| C1 | MachineChrome.kt:400、MachineChrome.kt:1162、ControlPanel.kt:697 | 同一段 `border(width = 1.dp, brush = verticalGradient(BorderTop, BorderSide, BorderSide), shape = RoundedCornerShape(8.dp))` 重复 3 次 → 可抽 `Modifier.skinBorder(radius)` |
| C2 | PeripheralSound.kt:176–180 与 AudioPlayer.kt:61–65 | AudioTrack.Builder 的 AudioAttributes 构造雷同 → 但编码不同（PCM_16 vs FLOAT）、缓冲策略不同，**不建议合**，只是看起来像 |

## D 类 — 试错阶段留下的行为冗余（要判断，可能影响功能）

| # | 位置 | 内容 | 说明 |
|---|------|------|------|
| D1 | MainActivity.kt:670–681 | IME 呼出序列：`delay(80) → requestFocus → delay(60) → showIme → delay(200) → 再 showIme` | 来自 v147~v151 反复试错。**真正生效的是 v151 的 imeVisible 判断**（onToggleIme 用真实可见性）。这一串里的第二次 showIme、两次 delay 是否还需要？**建议保留**（第一次 show 偶发被丢，第二次是兜底；删了有回归风险），但可简化 |
| D2 | MainActivity.kt:1471 | `onFocusChanged` 里 `if (isFocused && keyboardOn && imeOn) showIme(...)` | v150 加的，当时没解決问题（焦点早已在，不会再触发）。现在作为补路径无害，**可留可删** —— 我倾向留（成本极低、万一 focus 真重新拿到就有用） |
| D3 | MainActivity.kt:453 | `imeTick` 状态 + `LaunchedEffect` key 里的它 | v149 加的。有 imeVisible 之后，「IME 不可见但 imeOn 已是 true」这个组合仍可能出现 → 仍需 imeTick 强制重跑。**建议保留** |
| D4 | UiSfx.kt | 8 处 `log(...)` + `log()` 函数（`android.util.Log.d`，TAG=UiSfx） | v132–v141 调试音效时留下的。现在音效正常，日志只在 logcat 可见，**不占性能**。可删成静默，也可留作日后排查。**建议留**（无害，排查有用） |
| D5 | UiSfx.kt | 大段历史注释（v132–v140 自建 AudioTrack 试错记录、peak=9956 等） | 注释偏长但记录了「为什么改用 SoundPool + 为什么用 USAGE_ASSISTANCE_SONIFICATION」—— 这是真教训，**建议精简但保留结论** |

## E 类 — 已确认功能，不动

`UiSfx` 播放逻辑、`AboutDialog` 动态模糊（aboutShot/PixelCopy 33ms 抓帧）、
`PeripheralPanels` 面板、`MachineChrome` 顶栏/功能键栏、`ControlPanel`、
`TvRenderer`/`EglCore` 3D、`YuxingModem`、`TapeAudio`/`TapeExport`、`AudioPlayer`
→ **只删其中确认为死的符号（A/B 类），不改逻辑。**

## 建议执行顺序

1. 先做 **A + B**（死代码 + 未使用 import）：风险最低，编译器会立刻验证。
2. 再评估 **C1**（三处 border 抽公共函数）：需要确认皮肤常量语义。
3. **D 类** 逐条过，确认哪条要动（我建议 D 类**基本不动**，只精简注释）。
4. **E 类** 不动。
