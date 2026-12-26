package com.ymingbo.ember

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.foundation.layout.widthIn

/**
 * 控制面板 —— 分类与 Web 版侧边栏一致。
 *
 * Web 版 .sidebar 的 panel-title 顺序是：渲染 / 控制 / 机型卡带 / 声音 / 截图。
 * 外设（Modem/软驱/打印机/磁带）在 Web 版是各自独立的面板/弹窗，
 * 原生版把它们收进「外设」这个分类里。
 *
 * 所以原生版的标签顺序定为：
 *   渲染 · 控制 · 机型 · 外设
 *
 * 布局形态：常驻在画面下方（**不是** ModalBottomSheet）——
 * 展开着就能边看画面边调参数，不像底部弹窗那样把画面整个盖住。
 */

/**
 * 面板外框：暗底 + 细边 + 圆角，与顶栏底栏同一套机箱皮肤。
 *
 * Web 版的 .panel 是三层叠加：
 *   · 底色   --bg-surface 上再盖一层 linear-gradient(180deg,#282f39,#222a33)
 *   · 边框   1px #353f46，但**上边缘更亮** #46515a —— 光从上方来
 *   · 立体感 --bevel: inset 0 1px rgba(255,255,255,.13)（上沿高光）
 *                     inset 0 -2px rgba(6,10,14,.44)（下沿暗压）
 * Compose 的 border 画不出 inset，所以拆成：底板 + 顶部 1px 高光线
 * + 底部 2px 暗线，三层叠出同样的「一片有厚度的金属板」观感。
 */
@Composable
private fun PanelCard(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(2.dp))
            /* 底板：Web 版 .panel 的上下渐变，上浅下深。 */
            .background(
                Brush.verticalGradient(listOf(Color(0xFF282F39), Color(0xFF222A33))),
                RoundedCornerShape(2.dp),
            )
            .border(1.dp, Color(0xFF353F46), RoundedCornerShape(2.dp))
            /* 上沿 1px 高光：inset 0 1px rgba(255,255,255,.13) */
            .drawBehind {
                drawLine(
                    color = Color(0x21FFFFFF),
                    start = Offset(0f, 0.5f),
                    end = Offset(size.width, 0.5f),
                    strokeWidth = 1f,
                )
            }
            /* 下沿 2px 暗压：inset 0 -2px rgba(6,10,14,.44) */
            .drawBehind {
                drawLine(
                    color = Color(0x700A0E0F),
                    start = Offset(0f, size.height - 1f),
                    end = Offset(size.width, size.height - 1f),
                    strokeWidth = 2f,
                )
            }
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        /* 面板标题用丝印样式：全大写 + 1.6px 字距 + 蚀刻阴影 +
           右侧「左实右淡」的渐隐分隔线（.panel-title::after）。 */
        SilkscreenTitle(title)
        Spacer(modifier = Modifier.height(9.dp))   /* .panel-title { margin: 0 0 9px } */
        content()
    }
}


/** 开关行：左侧标签 + 右侧拨动块。对应 Web 版 .switch。 */
@Composable
private fun ToggleRow(label: String, hint: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clickable { UiSfx.get(context).toggle(!on); onChange(!on) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = label, color = MachineSkin.TextPrimary, fontSize = 9.sp)
            if (hint.isNotEmpty()) {
                Text(text = hint, color = MachineSkin.TextMuted, fontSize = 9.sp, maxLines = 2)
            }
        }
        ToggleSwitch(on, onChange)
    }
}

/** 拨动开关本体（不含标签）。对应 Web 版 .switch 的滑块。 */
@Composable
private fun ToggleSwitch(on: Boolean, onChange: (Boolean) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Box(
        modifier = Modifier
            .width(38.dp)
            .height(20.dp)
            .clip(RoundedCornerShape(50))
            .background(if (on) MachineSkin.Accent.copy(alpha = 0.35f) else Color(0xFF3A434D))
            .border(
                1.dp,
                if (on) MachineSkin.Accent.copy(alpha = 0.7f) else MachineSkin.BorderSide,
                RoundedCornerShape(50),
            )
            .clickable { UiSfx.get(context).toggle(!on); onChange(!on) },
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 3.dp)
                .size(14.dp)
                .clip(RoundedCornerShape(50))
                .background(if (on) MachineSkin.Accent else MachineSkin.TextMuted),
        )
    }
}

/** 一行普通操作按钮（无选中态，点一次执行一次）。 */
/**
 * 一行按钮。第一个参数是按钮描述，后面是各自的回调。
 *
 *   · 开机按钮随状态有颜色变化 → 照 Web 版 .power-btn 四态配色
 *   · 只有有存档数据时读档按钮才亮 → disabled 时压到 40% 透明
 *   · 按钮质感跟 Web 版一致 → 统一走 keycap 修饰符
 */
internal data class ActionButton(
    val label: String,
    val onClick: () -> Unit,
    val enabled: Boolean = true,
    /** 电源键的颜色态；非电源键给 null。 */
    val powerState: PowerState? = null,
)

/** 电源键四态（对应 Web 版 .power-btn.is-off / .is-ready / .is-on / .is-paused）。 */
internal enum class PowerState { Off, Ready, On, Paused }

@Composable
private fun ActionRow(vararg buttons: ActionButton) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pressedIndex by remember { mutableStateOf(-1) }
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        buttons.forEachIndexed { idx, btn ->
            /* 按下视觉：translateY(1px)。Web 版注释强调「不改底边宽度」——
               高度恒定，旁边元素不会跳。这里用 offset 实现同样的 1dp 位移。 */
            val pressed = pressedIndex == idx
            Box(
                modifier = Modifier
                    .weight(1f)
                    .offset(y = if (pressed) 1.dp else 0.dp)
                    .keycap(pressed = pressed, enabled = btn.enabled)
                    /* 电源键的状态色：半透明叠在键帽渐变之上，
                       不实色覆盖 —— 实色会把键帽的高光暗部全盖掉，
                       立体感一没，轮廓就「涨」一圈。 */
                    .then(
                        if (btn.powerState != null) {
                            Modifier.background(
                                Brush.verticalGradient(
                                    when (btn.powerState) {
                                        PowerState.Off -> listOf(Color(0x4D1F6FEB), Color(0x4D1F6FEB))
                                        PowerState.Ready -> listOf(Color(0xBF1F6FEB), Color(0xBF1F6FEB))
                                        PowerState.On -> listOf(Color(0x8C3FDC72), Color(0x8C3FDC72))
                                        PowerState.Paused -> listOf(Color(0xB3238654), Color(0xB3238654))
                                    },
                                ),
                                RoundedCornerShape(2.dp),
                            )
                        } else {
                            Modifier
                        },
                    )
                    /* 用 press 交互自行记录按下态（点完立刻回落），
                       这样「按下变暗 + 下移 1dp」跟 Web 的 :active 一致。 */
                    .pointerInput(btn.enabled) {
                        if (!btn.enabled) return@pointerInput
                        detectTapGestures(
                            onPress = {
                                pressedIndex = idx
                                tryAwaitRelease()
                                pressedIndex = -1
                            },
                            onTap = {
                                /* 按钮音效：照 Web 版 uiSfx.key()。 */
                                UiSfx.click(context)
                                btn.onClick()
                            },
                        )
                    }
                    .padding(horizontal = 4.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = btn.label,
                    color = Color(0xFFE9EFF5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.3.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 渲染面板（对应 Web 版 .panel「渲染」）。
 *
 * Web 版有三项：渲染模式 / 画面色彩 / 场频。
 * 原生版：
 *   · 扫描线 —— 2D 路径的暗纹效果
 *   · 3D 电视 —— GLES2 完整 pass 链（外壳网格 + 辉光 + 扫描线），
 *     与网页版 tvRenderer 同一套管线
 */
@Composable
internal fun RenderPanel(
    controller: EmulatorController,
    colorMode: Int,
    onColorMode: (Int) -> Unit,
    scanlines: Boolean,
    onScanlines: (Boolean) -> Unit,
    use3d: Boolean,
    onUse3d: (Boolean) -> Unit,
) {
    PanelCard(title = "渲染", modifier = Modifier.padding(top = 0.dp)) {
        val colorIndex = colorMode.coerceIn(0, 2)
        val colorLabel = listOf("彩色", "绿屏", "黑白")[colorIndex]
        val context = LocalContext.current

        /* 两行按三列对齐排布（对齐 Web 版 .render-mode-row / .render-options 的语义）：
         *     标签列    开关列          按钮列
         *   3D 电视   [开关]          [彩色 ▸]
         *   扫描线    [开关]   [保存当前画面]
         * 标签后面紧跟开关（不拉满整行），开关列等宽、按钮列等宽 ——
         * 两行的开关上下对齐、两颗按钮上下对齐，看着才齐整。 */
        val labelWidth = 56.dp
        val switchWidth = 46.dp
        val buttonWidth = 116.dp

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("3D 电视", color = MachineSkin.TextPrimary, fontSize = 12.sp,
                modifier = Modifier.width(labelWidth))
            Box(Modifier.width(switchWidth), contentAlignment = Alignment.CenterStart) {
                ToggleSwitch(use3d, onUse3d)
            }
            Spacer(Modifier.weight(1f))
            var colorPressed by remember { mutableStateOf(false) }
            Box(
                modifier = Modifier
                    .width(buttonWidth)
                    .offset(y = if (colorPressed) 1.dp else 0.dp)
                    .keycap(pressed = colorPressed, radius = 4.dp)
                    .pointerInput(colorIndex) {
                        detectTapGestures(
                            onPress = {
                                colorPressed = true
                                tryAwaitRelease()
                                colorPressed = false
                            },
                            onTap = { onColorMode((colorIndex + 1) % 3) },
                        )
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                when (colorIndex) {
                                    0 -> Brush.horizontalGradient(
                                        listOf(Color(0xFFE04A4A), Color(0xFF4AD07A), Color(0xFF4A8CE0)),
                                    )
                                    1 -> Brush.horizontalGradient(
                                        listOf(Color(0xFF1F6B33), Color(0xFF5BE08A)),
                                    )
                                    else -> Brush.horizontalGradient(
                                        listOf(Color(0xFF6E7176), Color(0xFFCFD2D6)),
                                    )
                                },
                            ),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(colorLabel, color = Color(0xFFE9EFF5), fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                    Text("▸", color = MachineSkin.TextMuted, fontSize = 10.sp)
                }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("扫描线", color = MachineSkin.TextPrimary, fontSize = 12.sp,
                modifier = Modifier.width(labelWidth))
            Box(Modifier.width(switchWidth), contentAlignment = Alignment.CenterStart) {
                ToggleSwitch(scanlines, onScanlines)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .width(buttonWidth)
                    .keycap(radius = 4.dp)
                    .pointerInput(controller.frameWidth, controller.frameHeight) {
                        detectTapGestures(onTap = {
                            saveScreenshot(context, controller)
                        })
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("保存当前画面", color = Color(0xFFE9EFF5), fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold)
            }
        }
        /* 3D 状态不直显在界面上（调试信息不留在界面上）；
           失败原因经 report3d 弹一次性 Toast。 */
    }
}

/**
 * 控制面板（对应 Web 版 .panel「控制」）。
 *
 * Web 版是：电源 / 复位 / 暂停 / 存档 / 读档。
 * 原生版按核心真实存在的 JNI 接口来配：电源（nativePowerOn/Off）、
 * 复位（nativeReset）、存档 / 读档（nativeSaveState/LoadState）。
 * ⚠️ 没有静音接口，所以不做「静音」按钮 —— 不造不存在的功能。
 */
@Composable
internal fun ControlPanel(
    controller: EmulatorController,
    stateNote: String,
    onStateNote: (String) -> Unit,
) {
    // 电源按钮文案是「开机 / 关机」，且状态跟真实电源走：
    // 外部（换机型、载入卡带）改变电源时也要同步上，否则按钮文案与实际相反。
    var powered by remember { mutableStateOf(controller.isPoweredOn) }
    /* 存档存在与否也要进 State：controller.hasSavedState 是普通 getter，
       不放进 State 的话「点了存档、读档按钮依旧不亮」—— Compose 不知道要重组。 */
    var canLoadUi by remember { mutableStateOf(controller.hasSavedState()) }
    /* 暂停态和「有没有机器」同样要进 State，否则按钮文字和禁用态不刷新。
       暂停是用户动作，500ms 轮询够快（Web 版是事件驱动，安卓这边低频同步即可）。 */
    var paused by remember { mutableStateOf(controller.isPaused) }
    var hasMachine by remember { mutableStateOf(controller.hasMachine) }
    LaunchedEffect(Unit) {
        while (true) {
            /* 这些 State 必须「值变才写」：每 500ms 无条件赋值会无谓地触发重组
             * （这块面板在页面里是常驻的，重组会连带动到父级布局）。
             * 注意这里是**双向同步**：换机型/换卡带时控制器会把存档作废，
             * 界面上的读档键要跟着熄灭，不能只置 true 不置 false。 */
            val p = controller.isPoweredOn
            if (powered != p) powered = p
            val ps = controller.isPaused
            if (paused != ps) paused = ps
            val hm = controller.hasMachine
            if (hasMachine != hm) hasMachine = hm
            val saved = controller.hasSavedState()
            if (saved != canLoadUi) canLoadUi = saved
            kotlinx.coroutines.delay(500L)
        }
    }
    PanelCard(title = "控制") {
        /* 五键一行等分：开机|关机 / 暂停|继续 / 复位 / 存档 / 读档。
         * Web 版控制面板第一行是三颗：.power-btn（开机/关机）+ 暂停/继续 + 复位
         * （App.tsx:1160-1184）—— 不能漏掉暂停键，否则用户只能靠关电源来「停下」。
         * 也合并成一行而不是两行：每行两个键被拉得很宽，既浪费纵向空间又显得笨重；
         * Web 版 .machine-controls 用 grid 等分、padding-inline 4px，键窄反而更像。
         *
         * 读档键的可用状态必须读 State（canLoadUi，由 500ms 轮询同步）：
         * 若 `val canLoad = controller.hasSavedState()` 只在组合时读一次普通 getter，
         * 点「存档」成功后没有任何 State 变化 → Compose 不重组 →
         * 这个值永远停在 false → 读档键一直灰着（看起来像「存了但用不了」）。
         *
         * 存档语义跟 Web 版一致：**只存内存、不落盘**，刷新/退出即失效
         * （App.tsx:301「存档字节块通常几百 KB，刷新页面即失效」）。 */
        val canLoad = canLoadUi
        ActionRow(
            ActionButton(
                label = if (powered) "关机" else "开机",
                powerState = if (powered) PowerState.On else PowerState.Off,
                enabled = hasMachine,
                onClick = {
                    val next = !powered
                    if (next) controller.powerOn() else controller.powerOff()
                    powered = next
                    onStateNote(if (next) "已开机" else "已关机")
                },
            ),
            ActionButton(
                label = if (paused) "继续" else "暂停",
                powerState = if (paused) PowerState.Paused else null,
                /* Web 版：disabled={!running} —— 没在跑就无所谓暂停。 */
                enabled = powered && hasMachine,
                onClick = {
                    if (paused) controller.resume() else controller.pause()
                    paused = !paused
                    onStateNote(if (paused) "已暂停" else "已继续")
                },
            ),
            ActionButton(
                label = "复位",
                enabled = powered,
                onClick = {
                    controller.reset()
                    onStateNote("已复位")
                },
            ),
            ActionButton(
                label = "存档",
                enabled = powered,
                onClick = {
                    val ok = controller.saveState()
                    /* 直接写 State，不必等下一轮 500ms 轮询 —— 点了就要立刻亮。 */
                    if (ok) canLoadUi = true
                    /* 「请先关闭 Modem 再存档」是核心的合理限制（yuxing.cpp:282），
                       不是故障 —— modem 开着时裕兴存档必然被拒，
                       因为连接状态不可序列化。 */
                    val reason = controller.lastSaveError
                    onStateNote(
                        /* 文案跟 Web 版对齐、只显示一行：
                         * Web 版 handleSaveState（App.tsx:765/767）就两种 ——
                         *   成功 → showNotice('已存档', 'ok')
                         *   失败 → showNotice(error.message, 'warn')   ← **直接透出原文**
                         * 不做任何改写、不补指引（擅自扩写会变长并被折成两行）。
                         * 读档同理（App.tsx:777/779：已恢复存档 / error.message）。 */
                        when {
                            ok -> "已存档"
                            reason.isNotBlank() -> reason
                            else -> "存档失败"
                        },
                    )
                },
            ),
            ActionButton(
                label = "读档",
                enabled = powered && canLoad,
                onClick = {
                    /* 照 Web 版 App.tsx:777/779：
                       成功「已恢复存档」，失败透出核心原文。 */
                    onStateNote(
                        if (controller.loadState()) {
                            "已恢复存档"
                        } else {
                            controller.lastSaveError.ifBlank { "读档失败" }
                        },
                    )
                },
            ),
        )
        if (stateNote.isNotEmpty()) {
            Text(
                text = stateNote,
                color = MachineSkin.TextMuted,
                fontSize = 10.sp,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/* 四个外设从「外设」二级标签提为一级标签后，PeripheralPanelHost 这个二级容器
 * 就没有存在意义了。各面板直接由 ControlPanelHost 的 when 分支渲染。 */

/**
 * 控制面板外壳：一级分类标签 + 对应内容，常驻在画面下方。
 *
 * 用 Column + verticalScroll 而不是 ModalBottomSheet：
 *   · 弹窗会把画面整个盖住，违背「下面的空间用来放控制面板」的意图
 *   · 面板高度固定（约 240dp），内容多时内部滚动，绝不挤压上方画面
 */
@Composable
internal fun ControlPanelHost(
    modifier: Modifier = Modifier,
    controller: EmulatorController,
    modemUi: ModemUiState,
    /* modem 的动作回调走显式参数，不能塞进 ModemUiState
     * （原因见 PeripheralPanels.kt 里 ModemPanel 的注释）：
     * State 里带 lambda 字段 → 每次 copy 都新建 lambda → equals 恒为 false
     * → 每秒 10 次全页重组。显式参数两全：回调稳定、State 纯粹。 */
    onToggleModemPower: (Boolean) -> Unit,
    peripheralRevision: Long,
    tab: String,
    onTab: (String) -> Unit,
    colorMode: Int,
    onColorMode: (Int) -> Unit,
    scanlines: Boolean,
    onScanlines: (Boolean) -> Unit,
    use3d: Boolean,
    onUse3d: (Boolean) -> Unit,
    stateNote: String,
    onStateNote: (String) -> Unit,
    onPickMachine: (MachineEntry) -> Unit,
    /** 点「浏览」时由上层弹系统文件选择器。 */
    onBrowseLocalRom: () -> Unit = {},
    /** 当前运行的 ROM 显示名与来源（上层轮询 controller 字段后传入）。 */
    currentRomName: String = "",
    currentRomFromLocal: Boolean = false,
    /** 一级标签栏实测高度（px）：上层用它算标签栏下沿，把 toast 贴在下面。 */
    onTabBarHeight: (Float) -> Unit = {},
) {
    val context = LocalContext.current
    var machines by remember(controller) { mutableStateOf<List<MachineEntry>>(emptyList()) }
    var floppyCatalog by remember(controller) { mutableStateOf<List<BuiltinFloppy>>(emptyList()) }
    var modemLogo by remember(context) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(controller, context) {
        machines = withContext(Dispatchers.IO) {
            MachineEntry.load(controller).also { MachineEntry.rememberLabels(it) }
        }
        floppyCatalog = withContext(Dispatchers.IO) { BuiltinFloppy.load(controller) }
        modemLogo = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("yuxing-modem-logo.png").use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()
        }
    }

    /* 一级分类标签：四个外设不塞进「外设」二级标签（多一层点击才能碰到软驱），
     * 全部**提为一级标签**：
     *   机型 · 控制 · 软驱 · modem · 磁带 · 打印机
     *
     * modem 不是所有机型都有，依据 hooks/useEmulator.ts:688：
     *   setHasLocalModem((machine === 'yuxing98' || machine === 'yuxingf')
     *                    && instance.hasYuxingModem());
     *
     * 只有裕兴 98 型和 F 型整机带 modem 接口，其它机型（步步高、小霸王、
     * 学习机、卡带）根本没有这个硬件，显示了也点不出任何东西。
     */
    val machine = controller.currentMachineId
    val hasModem = machine == "yuxing98" || machine == "yuxingf"

    val tabs = buildList {
        add("machine" to "机型")
        add("control" to "控制")
        add("floppy" to "软驱")
        if (hasModem) add("modem" to "调制解调器")
        add("tape" to "磁带")
        add("printer" to "打印机")
    }

    /* 切换机型后标签数会变。若当前停在 modem 而新机型不支持，
     * 必须自动挪到「软驱」，否则 tab 指向一个不存在的分支 → 内容区空白。 */
    LaunchedEffect(hasModem) {
        if (!hasModem && tab == "modem") onTab("floppy")
    }
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        /* 一级分类标签条。
         *
         * 最多 6 个标签（机型/控制/软驱/modem/磁带/打印机）。
         * 若每个用 weight(1f) 均分：手机宽度 411dp 减去边距后，6 个标签
         * 每个约 63dp，而"打印机"三个字在 11sp 下约 33dp + 内边距就快贴边了。
         * 所以 **按内容自适应宽度 + 横向滚动**：
         *   · 标签少时（非裕兴机型只有 5 个）自然排开，不会留大片空白
         *   · 标签多或屏窄时可横向滑，字号不用缩，点按目标也够大
         *
         * 诊断行不常驻界面（布局诊断交 Toast：
         * EmulatorSurfaceView.report3d）。
         *
         * 标签栏的悬浮感与顶栏一致：
         *   ① 整条走 floatingCard —— 和顶栏同一套双层投影 + 顶部内高光，
         *      看起来是浮在点阵背板上的另一块铭牌
         *   ② 选中项做成「凸起的键帽」（keycap），未选中项透明 ——
         *      物理开关的选中就是「按下去留在里面」，键帽形态正好表达这个
         */
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .floatingCard(radius = 8.dp)
                .background(MachineSkin.Panel, RoundedCornerShape(8.dp))
                .skinBorder()
                .padding(horizontal = 4.dp, vertical = 4.dp)
                /* 高度上报给上层：toast 需要「标签栏下沿」这个 y 坐标。 */
                .onGloballyPositioned { coords -> onTabBarHeight(coords.size.height.toFloat()) }
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            for ((key, label) in tabs) {
                val selected = tab == key
                Box(
                    modifier = Modifier
                        .then(
                            if (selected) {
                                /* 选中：实键帽 + 略微内缩的 1dp 位移，像被按下去留在里面。 */
                                Modifier.keycap(radius = 6.dp)
                            } else {
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(Color.Transparent)
                            },
                        )
                        .clickable { UiSfx.click(context); onTab(key) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = if (selected) Color(0xFFE9EFF5) else MachineSkin.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                    )
                }
            }
        }
        // 内容区：**吃满剩余高度**，内容超出时才滚动。
        //
        // 内容区：**吃满剩余高度**，内容超出时才滚动。
        // 不能固定 210dp：屏幕高一点就会在面板底下留一条空白。
        // weight(1f) 把剩余空间全吃下来，内容少时就是一块空面板（视觉上填满），
        // 内容多时才在内部滚动。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(top = 6.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            androidx.compose.runtime.key(peripheralRevision) {
            when (tab) {
                // 「控制」= Web 版的「渲染」+「控制」两块合起来。
                "control" -> Column {
                    ControlPanel(controller, stateNote, onStateNote)
                    Spacer(modifier = Modifier.height(8.dp))
                    RenderPanel(controller, colorMode, onColorMode, scanlines, onScanlines, use3d, onUse3d)
                    Spacer(modifier = Modifier.height(8.dp))
                    CheatPanel(controller)
                }
                "machine" -> Column {
                    PanelCard(title = "机型 / 卡带") {
                        Column(modifier = Modifier.padding(top = 6.dp)) {
                            MachinePicker(
                                entries = machines,
                                controller = controller,
                                onPicked = onPickMachine,
                                onBrowseLocal = onBrowseLocalRom,
                                currentRomName = currentRomName,
                                currentFromLocal = currentRomFromLocal,
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    SlotPanel(controller)
                }
                /* 四个外设各自独占一级标签，不再套二级标签。
                 * 每个都用 PanelCard 包一层，保持与其它分类一致的机箱皮肤。 */
                "floppy" -> PanelCard(title = "软驱") { FloppyPanel(controller, floppyCatalog) }
                "modem" -> PanelCard(title = "调制解调器") { ModemPanel(modemUi, modemLogo, onToggleModemPower) }
                "tape" -> PanelCard(title = "磁带") { TapePanel(controller) }
                "printer" -> PanelCard(title = "打印机") { PrinterPanel(controller) }
            }
            }
        }
    }
}


/**
 * 金手指面板：输入 NES Game Genie 码（6 或 8 位字母），加进本机型的金手指表。
 *
 * 与 Web 版 w3.17.26 的「金手指」面板对齐：同一行内是输入框 + 添加 + 清空 + 计数。
 * 实际生效走共享 C API（ember_cheat_add_game_genie），Web 与安卓是同一套核心逻辑。
 */
@Composable
internal fun CheatPanel(controller: EmulatorController) {
    var code by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var total by remember { mutableIntStateOf(0) }

    /* 计数要跟着核心走：添加/清空后同步一次即可（低频操作，不需要轮询）。 */
    fun refreshTotal() {
        total = controller.cheatCount()
    }

    PanelCard(title = "金手指") {
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            /* Web 版 .cheat-input { flex: 1 1 0; min-width: 0 } —
               输入框占满剩余宽度，两个键帽固定最小 44dp，不许被挤扁。 */
            BasicTextField(
                value = code,
                onValueChange = { text ->
                    /* Game Genie 码只有字母与数字，统一大写便于用户核对。 */
                    code = text.uppercase().filter { it.isLetterOrDigit() }.take(12)
                },
                singleLine = true,
                textStyle = androidx.compose.ui.text.TextStyle(
                    color = MachineSkin.TextPrimary,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.5.sp,
                    textAlign = TextAlign.Start,
                ),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(28.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0xFF12171D))
                    .border(1.dp, Color(0xFF39414A), RoundedCornerShape(3.dp))
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (code.isEmpty()) {
                            Text(
                                text = "Game Genie 码",
                                color = MachineSkin.TextMuted,
                                fontSize = 11.sp,
                            )
                        }
                        inner()
                    }
                },
            )
            /* 键帽：照 ActionRow 的键帽样式，但宽度不抢输入框（Web 版 .btn-compact
               min-width:44px; flex:0 0 auto）。 */
            CompactKeycap("添加", enabled = code.isNotEmpty()) {
                val text = code.trim()
                if (text.isNotEmpty()) {
                    if (controller.addGameGenieCheat(text)) {
                        code = ""
                        notice = "已添加 $text"
                    } else {
                        notice = "金手指码无效"
                    }
                    refreshTotal()
                }
            }
            CompactKeycap("清空", enabled = total > 0) {
                controller.clearCheats()
                refreshTotal()
                notice = "已清空"
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (total > 0) "$total 项" else "无",
                color = MachineSkin.TextMuted,
                fontSize = 11.sp,
            )
            if (notice.isNotEmpty()) {
                Text(
                    text = notice,
                    color = MachineSkin.TextMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }
    }
}

/** 紧凑键帽按钮（Web: .btn.btn-compact，minWidth 44dp，不参与 weight 平分）。 */
@Composable
private fun CompactKeycap(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .widthIn(min = 44.dp)
            .height(28.dp)
            .offset(y = if (pressed) 1.dp else 0.dp)
            .keycap(pressed = pressed, enabled = enabled)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        UiSfx.click(context)
                        onClick()
                    },
                )
            }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = Color(0xFFE9EFF5),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
        )
    }
}

/**
 * 扩展槽面板：按当前机型列出全部扩展槽，每个槽一个下拉框。
 *
 * 与 Web 版 w3.17.29 的「扩展槽」面板对齐：下拉里是「空 / 内置卡 / ROM 卡 /
 * 选择卡 ROM…」。数据来自共享 C API（ember_list_slots 的 JSON），
 * 与 Web 是同一套核心逻辑。
 */
internal data class SlotChoiceView(
    val kind: String,
    val card: String?,
    val file: String?,
    val name: String,
)

internal data class SlotRowView(
    val slot: Int,
    /** 槽里插着的卡：结构与上游 api::SlotCardInfo 一致的嵌套对象；空槽为 null */
    val card: SlotChoiceView?,
    val acceptsRomCards: Boolean,
    val choices: List<SlotChoiceView>,
)

private fun parseCardInfo(o: org.json.JSONObject): SlotChoiceView = SlotChoiceView(
    kind = o.optString("kind", ""),
    card = o.optString("card", "").ifEmpty { null },
    file = o.optString("file", "").ifEmpty { null },
    name = o.optString("name", ""),
)

private fun parseSlotRows(json: String): List<SlotRowView> = runCatching {
    val array = org.json.JSONArray(json)
    (0 until array.length()).map { i ->
        val item = array.getJSONObject(i)
        val choices = item.optJSONArray("choices") ?: org.json.JSONArray()
        SlotRowView(
            slot = item.getInt("slot"),
            card = item.optJSONObject("card")?.let { parseCardInfo(it) },
            acceptsRomCards = item.optBoolean("acceptsRomCards", false),
            choices = (0 until choices.length()).map { j -> parseCardInfo(choices.getJSONObject(j)) },
        )
    }
}.getOrDefault(emptyList())

@Composable
internal fun SlotPanel(controller: EmulatorController) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var rows by remember { mutableStateOf<List<SlotRowView>>(emptyList()) }
    var notice by remember { mutableStateOf("") }
    var pendingSlot by remember { mutableStateOf(-1) }

    /* 读槽位走模拟线程：post 到模拟线程执行，回写 State。
       ⚠️ 注意 hasSlots()/listSlotsJson() 内部**不能**用 call{}：
       那会把任务 post 回同一个模拟线程再 latch.await()，等于模拟线程等自己 → 永久死锁。
       这两个接口已改为直接读原生，详见 EmulatorController 里的说明。 */
    fun refresh() {
        controller.post {
            val next = if (controller.hasSlots()) parseSlotRows(controller.listSlotsJson()) else emptyList()
            if (next != rows) rows = next
        }
    }

    /* 机型切换后槽位清单会变：低频轮询即可（和面板其它状态一致）。 */
    LaunchedEffect(controller) {
        refresh()
        while (true) {
            kotlinx.coroutines.delay(800L)
            refresh()
        }
    }

    val composeContext = LocalContext.current
    val cardRomPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val slot = pendingSlot
        if (slot < 0) return@rememberLauncherForActivityResult
        val bytes = runCatching {
            composeContext.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()
        val name = uri.lastPathSegment?.substringAfterLast('/') ?: "card.rom"
        if (bytes == null) {
            notice = "卡 ROM 读取失败"
            return@rememberLauncherForActivityResult
        }
        if (controller.importCardRom(name, bytes)) {
            if (controller.insertCardFile(slot, name)) notice = "槽 $slot：已插 $name（重启后生效）" else notice = "插卡失败"
        } else {
            notice = "卡 ROM 导入失败"
        }
        refresh()
    }

    if (rows.isEmpty()) return

    PanelCard(title = "扩展槽") {
        Column(modifier = Modifier.padding(top = 6.dp)) {
            rows.forEach { row ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "槽 ${row.slot}",
                        color = MachineSkin.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.width(44.dp),
                    )
                    var expanded by remember { mutableStateOf(false) }
                    var anchorLeftPx by remember { mutableIntStateOf(0) }
                    var anchorTopPx by remember { mutableIntStateOf(0) }
                    var anchorBottomPx by remember { mutableIntStateOf(0) }
                    var anchorWidthPx by remember { mutableIntStateOf(0) }
                    val current = row.card?.name ?: "空"
                    Box(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(30.dp)
                                .onGloballyPositioned { coords ->
                                    val position = coords.positionInWindow()
                                    anchorLeftPx = position.x.toInt().coerceAtLeast(0)
                                    anchorTopPx = position.y.toInt()
                                    anchorBottomPx = anchorTopPx + coords.size.height
                                    anchorWidthPx = coords.size.width
                                }
                                .background(
                                    Brush.verticalGradient(listOf(Color(0xFF39424B), Color(0xFF2A323A))),
                                    RoundedCornerShape(4.dp),
                                )
                                .border(1.dp, Color(0xFF3A4852), RoundedCornerShape(4.dp))
                                .clickable {
                                    /* 按钮音效（下拉展开用 pick）。 */
                                    UiSfx.get(context).pick()
                                    expanded = true
                                }
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = current,
                                color = if (row.card == null) Color(0xFF8A94A0) else Color(0xFFECF1F6),
                                fontSize = 12.sp,
                                fontWeight = if (row.card == null) FontWeight.Normal else FontWeight.SemiBold,
                                fontStyle = if (row.card == null) FontStyle.Italic else FontStyle.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text("▾", color = Color(0xFFA9B3BC), fontSize = 11.sp)
                        }
                        SlideMenuPopup(
                            expanded = expanded,
                            onDismiss = { expanded = false },
                            anchorLeftPx = anchorLeftPx,
                            anchorTopPx = anchorTopPx,
                            anchorBottomPx = anchorBottomPx,
                            anchorWidthPx = anchorWidthPx,
                            maxMenuHeightDp = 300.dp,
                        ) {
                            Text(
                                "空",
                                color = Color(0xFFECF1F6),
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expanded = false
                                        if (row.card != null) {
                                            if (controller.removeCard(row.slot)) notice = "槽 ${row.slot}：已卸卡（重启后生效）"
                                            refresh()
                                        }
                                    }
                                    .padding(horizontal = 16.dp, vertical = 8.dp),
                            )
                            row.choices.forEach { choice ->
                                val selected = (choice.kind == "builtin" && choice.card == row.card?.card) ||
                                    (choice.kind == "rom" && choice.file == row.card?.file)
                                Text(
                                    choice.name,
                                    color = if (selected) Color(0xFFFFC857) else Color(0xFFECF1F6),
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            expanded = false
                                            val ok = if (choice.kind == "rom" && choice.file != null)
                                                controller.insertCardFile(row.slot, choice.file)
                                            else if (choice.card != null)
                                                controller.insertCard(row.slot, choice.card)
                                            else false
                                            notice = if (ok) "槽 ${row.slot}：已插 ${choice.name}（重启后生效）" else "插卡失败"
                                            refresh()
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                            if (row.acceptsRomCards) {
                                Text(
                                    "选择卡 ROM…",
                                    color = Color(0xFFECF1F6),
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            expanded = false
                                            pendingSlot = row.slot
                                            cardRomPicker.launch(arrayOf("application/octet-stream", "*/*"))
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
            if (notice.isNotEmpty()) {
                Text(
                    text = notice,
                    color = MachineSkin.TextMuted,
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/**
 * 保存当前画面为 PNG（对应 Web 版 captureScreenshot）。
 *
 * 画面就取控制器最近一帧的 RGBA 像素 —— 与屏幕上显示的同源，不走屏幕抓屏，
 * 所以分辨率恒定、不受缩放影响。
 *
 * 核心帧缓冲的 alpha 不参与显示（很多像素 alpha 为 0），直接当 Bitmap 用会出现
 * 半透明发灰 —— 照 Web 版的做法把 alpha 全置 255。
 *
 * 落盘走 MediaStore 进相册（Pictures/ember）：Android 10 以上不需要任何权限；
 * Android 9 及以下写公共目录要 WRITE_EXTERNAL_STORAGE，在 Manifest 里声明。
 */
internal fun saveScreenshot(context: android.content.Context, controller: EmulatorController) {
    val w = controller.frameWidth
    val h = controller.frameHeight
    val src = controller.frameBuffer
    if (w <= 0 || h <= 0 || src.size < w * h * 4) {
        android.widget.Toast.makeText(context, "当前没有画面可截", android.widget.Toast.LENGTH_SHORT).show()
        return
    }
    try {
        /* 复制一份并把 alpha 全置 255：Bitmap 用 ARGB_8888，RGBA 次序与内存一致。 */
        val pixels = src.copyOf(w * h * 4)
        var i = 3
        while (i < pixels.size) {
            pixels[i] = 255.toByte()
            i += 4
        }
        val bitmap = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(pixels))

        val ts = java.text.SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", java.util.Locale.US)
            .format(java.util.Date())
        val fileName = "ember-$ts.png"

        val resolver = context.contentResolver
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ember")
            }
            val uri = resolver.insert(
                android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values,
            )
            if (uri == null) {
                bitmap.recycle()
                android.widget.Toast.makeText(context, "保存失败", android.widget.Toast.LENGTH_SHORT).show()
                return
            }
            resolver.openOutputStream(uri)?.use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        } else {
            @Suppress("DEPRECATION")
            val dir = android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_PICTURES,
            ).let { java.io.File(it, "ember") }
            if (!dir.exists()) dir.mkdirs()
            val file = java.io.File(dir, fileName)
            java.io.FileOutputStream(file).use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        bitmap.recycle()
        android.widget.Toast.makeText(context, "已保存到相册 Pictures/ember", android.widget.Toast.LENGTH_SHORT).show()
    } catch (_: Exception) {
        android.widget.Toast.makeText(context, "保存失败", android.widget.Toast.LENGTH_SHORT).show()
    }
}
