package com.ymingbo.ember

import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.material3.LocalTextStyle
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf

/**
 * 机箱配色 —— 与 Web 版 app.css 对齐（顶栏 #202730、边框 #39414a、上沿 #49545f）。
 *
 * Web 版是「一块悬浮金属铭牌」的观感：底色比机箱亮一档，顶部有一道倒角高光，
 * 下沿一道深缝把顶栏和画面区分开。这里用渐变 + 边框复现同样的层次，
 * 而不是用 Material 默认的纯色 Card（那样看起来就是个网页按钮）。
 */
internal object MachineSkin {
    /** 面板底色（顶栏 / 底栏 / 抽屉统一）。 */
    val Panel = Color(0xFF202730)
    /** 面板渐变高光：左上斜向一片极淡的青色，模拟金属反光。 */
    val PanelHighlightStart = Color(0x1251D3ED)
    val PanelHighlightEnd = Color(0x0051D3ED)
    /** 边框：上沿亮、下沿暗，做出实体厚度。 */
    val BorderTop = Color(0xFF49545F)
    val BorderSide = Color(0xFF39414A)
    /** 画面区外壳（比面板更暗，让画面「沉」进去）。 */
    val ScreenBezel = Color(0xFF12171D)
    /** 正文 / 强调 / 弱化文字。 */
    val TextPrimary = Color(0xFFD3DEE5)
    val TextMuted = Color(0xFF8A9AA6)
    val Accent = Color(0xFF51D3ED)
    val Warn = Color(0xFFFF8A80)
    val Ok = Color(0xFF7ED9A0)

    /* ---------------- 以下为 Web 版 app.css 设计令牌的直接对应 ----------------
     *
     * 按钮/面板/顶栏/标签的质感必须与 Web 版一致（实体机箱上的零件，不是网页 div）。
     * 三层做法是：
     *   ① 键帽：竖向渐变（上浅下深）+ 底边 3px 更暗的实体边 + 顶部 1px 白色内高光
     *   ② 面板/顶栏：顶部倒角高光 + 双层外投影（近处实影 + 远处虚影）
     *   ③ 按下：整体下移 1px（不改高度，避免整行跳动）
     */

    /** 键帽主面渐变（--key-bg: linear-gradient(180deg,#4e575f,#383f48)）。 */
    val KeyTop = Color(0xFF4E575F)
    val KeyBottom = Color(0xFF383F48)
    /** 悬停（--key-bg-hover）。 */
    val KeyHoverTop = Color(0xFF5A646F)
    val KeyHoverBottom = Color(0xFF404A54)
    /** 按下（--key-bg-active）：整体压暗，位移由 1px translate 表现。 */
    val KeyActiveTop = Color(0xFF39414A)
    val KeyActiveBottom = Color(0xFF2B3239)
    /** 键帽描边（--key-border）与底边实体边（--key-edge）。 */
    val KeyBorder = Color(0xFF272D34)
    val KeyEdge = Color(0xFF1B2026)
    /** 键帽顶部内高光（.btn box-shadow: inset 0 1px 0 rgba(255,255,255,.14)）。 */
    val KeyInsetTop = Color(0x24FFFFFF)

    /** 面板 bevel：顶部白色高光 + 底部深色内影（--bevel）。 */
    val BevelTop = Color(0x21FFFFFF)
    val BevelBottom = Color(0x70060A0E)

    /** 外投影两层：近处紧贴的实影 + 远处扩散虚影（顶栏用这套）。 */
    val ShadowNear = Color(0xB80A0E15)
    val ShadowFar = Color(0x5810141A)
    /** 面板标题的丝印蚀刻色（--etch）与其下方分隔线。 */
    val Etch = Color(0xFF8A9AA6)
    val EtchShadow = Color(0xFF181E25)
    /** 丝印分隔线：左侧实、右侧淡出（.panel-title::after 的两段渐变）。 */
    val EtchLineStart = Color(0xA6000000)
    val EtchLineEnd = Color(0x1F000000)
}

/**
 * 键帽质感修饰符 —— 对应 Web 版 `.btn`。
 *
 * 三层结构缺一不可，少任何一层都会「看起来像网页按钮」：
 *   ① 竖向渐变 180deg #4e575f → #383f48（上浅下深 = 光从上方来）
 *   ② 底部 3px 实体暗边 #1b2026（不是 border，是「键帽侧壁」，
 *      这是立体感的来源；只描一圈 1px 边框的话键帽会「涨平」）
 *   ③ 顶部 1px 白色内高光（inset 0 1px 0 rgba(255,255,255,.14)，
 *      光打在键帽上沿的那道反光）
 *
 * pressed 时换成 --key-bg-active（更暗），位移由调用方用 1dp offset 表现。
 */
internal fun Modifier.keycap(
    pressed: Boolean = false,
    enabled: Boolean = true,
    hovered: Boolean = false,
    radius: Dp = 2.dp,
): Modifier = this
    .alpha(if (enabled) 1f else 0.4f)   /* .btn:disabled { opacity: 0.4 } */
    .clip(RoundedCornerShape(radius))
    .background(
        Brush.verticalGradient(
            when {
                pressed -> listOf(MachineSkin.KeyActiveTop, MachineSkin.KeyActiveBottom)
                hovered -> listOf(MachineSkin.KeyHoverTop, MachineSkin.KeyHoverBottom)
                else -> listOf(MachineSkin.KeyTop, MachineSkin.KeyBottom)
            },
        ),
        RoundedCornerShape(radius),
    )
    .border(1.dp, MachineSkin.KeyBorder, RoundedCornerShape(radius))
    .drawBehind {
        /* ① 顶部 1px 内高光：画在内容之下，但覆盖在背景之上。 */
        drawRect(
            color = MachineSkin.KeyInsetTop,
            topLeft = Offset(0f, 0f),
            size = Size(this.size.width, 1.dp.toPx()),
        )
        /* ② 底部 3px 侧壁：压在底边上，形成「键帽是立起来的」厚度。 */
        val edge = 3.dp.toPx()
        drawRect(
            color = MachineSkin.KeyEdge,
            topLeft = Offset(0f, this.size.height - edge),
            size = Size(this.size.width, edge),
        )
    }

/**
 * 悬浮卡片修饰符 —— 对应 Web 版 `.topbar` / `.sidebar` 的「浮在点阵背板上」。
 *
 * 关键是**双层外投影**：近处一层紧贴的实影（0 2px 4px）+ 远处一层扩散虚影
 * （0 7px 19px）。深色背景上单层投影几乎看不出来，两层才有实体厚度。
 * 再加顶部 1px 白色内高光 + 上沿更亮的 border，做出「镶上去的铭牌」感。
 */
internal fun Modifier.floatingCard(
    radius: Dp = 8.dp,
    elevated: Boolean = true,
): Modifier = this
    .drawBehind {
        if (!elevated) return@drawBehind
        val r = radius.toPx()
        /* 远影：向下偏移 7dp、模糊 19dp。Compose 的 drawBehind 没有模糊，
           用多层同心圆角矩形叠加逼近扩散影（每层逐渐放大变淡）。 */
        val far = 7.dp.toPx()
        val farBlur = 19.dp.toPx()
        for (i in 6 downTo 1) {
            val t = i / 6f
            drawRoundRect(
                color = MachineSkin.ShadowFar.copy(alpha = MachineSkin.ShadowFar.alpha * (1f - t) * 0.5f),
                topLeft = Offset(farBlur * t * 0.35f, far + farBlur * t * 0.3f),
                size = Size(size.width + farBlur * t * 0.7f, size.height + farBlur * t * 0.7f),
                cornerRadius = CornerRadius(r + farBlur * t * 0.35f),
            )
        }
        /* 近影：向下 2dp、模糊 4dp —— 紧贴的那一道实边。 */
        val near = 2.dp.toPx()
        drawRoundRect(
            color = MachineSkin.ShadowNear,
            topLeft = Offset.Zero.let { Offset(it.x, near) },
            size = Size(size.width, size.height),
            cornerRadius = CornerRadius(r),
        )
        /* 顶部内高光：inset 0 1px rgba(255,255,255,.06)。 */
        drawRect(
            color = Color(0x0FFFFFFF),
            topLeft = Offset.Zero,
            size = Size(size.width, 1.dp.toPx()),
        )
        /* 底部内影：让卡片下沿「收」进去一点。 */
        drawRect(
            color = Color(0x33060A0E),
            topLeft = Offset(0f, size.height - 1.dp.toPx()),
            size = Size(size.width, 1.dp.toPx()),
        )
    }


/**
 * 面板镶边：1dp 渐变描边，上沿比其余三边亮一档（#49545f vs #39414a）——
 * 上沿倒角高光是「镶上去的铭牌」感的关键。三处面板共用。
 */
internal fun Modifier.skinBorder(radius: Dp = 8.dp): Modifier = this
    .border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            listOf(MachineSkin.BorderTop, MachineSkin.BorderSide, MachineSkin.BorderSide),
        ),
        shape = RoundedCornerShape(radius),
    )


/**
 * 丝印标题 —— 对应 Web 版 `.panel-title`（蚀刻字 + 右侧渐隐分隔线）。
 *
 * 10px 全大写、字距 1.6px、蚀刻灰、下方 1px 阴影；
 * 右边拉一条「左实右淡」的线，模仿丝网印刷的油墨走位。
 */
@Composable
internal fun SilkscreenTitle(text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = text.uppercase(),
            color = MachineSkin.Etch,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.6.sp,
            maxLines = 1,
            style = LocalTextStyle.current.copy(
                shadow = androidx.compose.ui.graphics.Shadow(
                    color = MachineSkin.EtchShadow,
                    offset = Offset(0f, 1f),
                    blurRadius = 0f,
                ),
            ),
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(1.dp)
                .drawBehind {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(MachineSkin.EtchLineStart, MachineSkin.EtchLineEnd),
                        ),
                    )
                    /* box-shadow: 0 1px 0 rgba(255,255,255,.06) —— 线的下沿一道极淡反光 */
                    drawRect(
                        color = Color(0x0FFFFFFF),
                        topLeft = Offset(0f, 1.dp.toPx()),
                        size = Size(size.width, 1.dp.toPx()),
                    )
                },
        )
    }
}

/**
 * 顶栏：状态灯 + 品牌 + 机型 + 帧率 + 键盘开关，**始终一行**。
 *
 * 顶栏必须保持一行文字，不换行：
 *   · 品牌名和机型名同一行左右排列（品牌大写粗体 + 机型名小字次要色），
 *     整个顶栏高度恒定在约 34dp
 *   · 所有 Text 都显式 maxLines = 1 + ellipsis，机型名再长也只会截断，
 *     绝不会把顶栏撑成两行（那会把画面往下推）
 *   · 机型名给 weight(1f) 吃掉剩余宽度，其余元素按内容定宽，不会互相挤爆
 */
@Composable
internal fun MachineTopBar(
    running: Boolean,
    /** 已开机但暂停 —— 灯用暗绿，跟「在跑」的亮绿区分开（Web 版 .is-paused）。 */
    paused: Boolean = false,
    /** 当前是否通电。关机（未通电）= Web 版 ready 态，灯为琥珀；没载入机器 = idle，暗底座。 */
    powered: Boolean = false,
    /** 是否已载入机器（Web 版有 instance）。用于把「关机」和「待机」区分成两种灯色。 */
    hasMachine: Boolean = false,
    /** 当前载入的是学习机机型 —— 标题后显示「学习机」徽标（Web 版 .tag-learn）。
     *  依据是核心 `keyboardIsMachineInput()`，不是机型清单里有没有 machine 字段。 */
    learningMachine: Boolean = false,
    fps: Float,
    statusNote: String,
    statusIsError: Boolean,
    /** 错误被确认后回调，用于清掉 lastError（否则红灯永久点亮）。 */
    onDismissError: () -> Unit = {},
    keyboardOn: Boolean,
    onToggleKeyboard: () -> Unit,
    /** 非学习机机型时强制关掉键盘栏（按钮消失，但 Activity 层的开关状态还在）。 */
    onForceKeyboardOff: () -> Unit = {},
    /** 触屏双手柄开关（照 Web 版顶栏「手柄」按钮）。 */
    padOn: Boolean = false,
    onTogglePad: () -> Unit = {},
    /** 全屏开关：隐藏/恢复系统状态栏与导航栏。 */
    fullscreenOn: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    onAbout: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    /* 错误原文弹窗开关（点状态文字上的红字打开）。 */
    var showError by remember { mutableStateOf(false) }
    /* 顶栏拥挤时「关于」被压扁、看不到文字：Row 里 [statusNote weight(1f)] 吃掉
     * 剩余宽度，剩下的 logo/标题/徽标/灯珠/帧率/四个按钮只按内容定宽；
     * 宽度不够时「关于」是纯文字钮（padding 8dp 横），最先被挤扁。
     *
     * 照 Web 版手机断点的省法（app.css:876 ~ 960）：
     *   · 手机上隐藏帧率读数（`.fps { display: none }`，省约 70dp）
     *   · 「关于」按钮在极小屏直接隐藏（≤350px），
     *     这里改成「保底宽度」而不是隐藏 —— 必须能看到文字。
     *
     * 用 BoxWithConstraints 拿实际宽度，宽度 < 400dp 时：
     *   · 不渲染帧率读数（与 Web 版一致：手机端 `display:none`）
     *   · 「关于」强制给保底宽度，不让它被压扁。 */
    BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
    ) {
    val compactBar = maxWidth < 400.dp
    /* 顶栏按钮的「图标+文字」是否展开 —— **按实际放得下算**，不是写死宽度：
       文字放得下就显示完整「图标+文字」，放不下才压缩掉文字只留图标。
       照 Web 版 .lbl-full / .lbl-icon 的断点切换（app.css:876 / 955）的同一语义。

       算法：量出三颗按钮在「图标+文字」形态下各自的实际宽度，加上其余固定元素
       （左右 padding、Row 间距、logo、标题、灯珠、帧率读数、关于钮）的占位，
       与顶栏可用宽度比较 —— 全放得下就展开，否则回退纯图标。 */
    val textMeasurer = rememberTextMeasurer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    val chipTextWidth: (String) -> Dp = { label ->
        val m = textMeasurer.measure(
            text = label,
            style = androidx.compose.ui.text.TextStyle(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.3.sp,
                lineHeight = 14.sp,
            ),
            maxLines = 1,
        )
        with(density) { m.size.width.toDp() }
    }
    val chipLabelWidths = listOf(
        chipTextWidth(if (keyboardOn) "收起键盘" else "键盘"),
        chipTextWidth(if (padOn) "收起手柄" else "手柄"),
        chipTextWidth(if (fullscreenOn) "退出全屏" else "全屏"),
    )
    /* 每颗按钮在展开态的宽度 = 图标 14dp + 间距 3dp + 文字宽 + 左右内边距 8dp*2。 */
    val chipExpandedWidth = chipLabelWidths.fold(0.dp) { acc, w ->
        acc + 14.dp + 3.dp + w + 16.dp
    }
    /* 其余元素的占位尽量按实测算，不写估算常数：
       左右 padding 20dp、Row 间距 7dp × 7 个间隙、logo 18dp、标题用 textMeasurer 量
       （点阵字体，实际宽度与字号相关，猜不准）、学习机徽标、灯珠 8dp、
       帧率读数（SegDisplay 四位数 + 标签）、关于钮。 */
    /* 8 位点阵字体：从 assets 加载 Web 版同款 Press Start 2P。
       用 remember 缓存 —— Font 是重对象，每次重组重建会掉帧。
       放在 Row 外面，是因为「量标题宽度」和「渲染标题」要用同一个 Font。 */
    val brandFont: androidx.compose.ui.text.font.Font? = remember {
        runCatching {
            androidx.compose.ui.text.font.Font(
                "fonts/press-start-2p.ttf",
                context.assets,
            )
        }.getOrNull()
    }
    val titleWidth = with(density) {
        textMeasurer.measure(
            text = "Ember FC",
            style = androidx.compose.ui.text.TextStyle(
                fontFamily = brandFont?.let { androidx.compose.ui.text.font.FontFamily(it) },
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal,
                letterSpacing = 0.sp,
            ),
            maxLines = 1,
        ).size.width.toDp()
    }
    /* Row 顶层元素最多 9 个（logo、标题、学习机徽标、灯珠、weight 项、
       帧率读数、三颗功能钮、关于），水平间距 7dp，故最多 8 个间隙。 */
    val othersWidth = 20.dp + 7.dp * 8 + 18.dp + titleWidth +
        (if (learningMachine) 20.dp else 0.dp) + 8.dp +
        (if (!compactBar && running) 62.dp else 0.dp) + 40.dp
    val showChipLabel = maxWidth >= othersWidth + chipExpandedWidth
    Row(
        /* 照 Web 版 .topbar：四周留缝透出点阵背板、radius 8、双层外投影，
           让它「浮」在机箱上而不是贴在边缘。
           margin 8px 8px 0 → 这里 padding(start/end 8, top 8, bottom 0)，
           下沿不留缝，紧贴下面的画面区。 */
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 8.dp)
            .floatingCard(radius = 8.dp)
            .background(
                // 底色并入渐变本身：Modifier.background(brush, color) 这个重载不存在，
                // 所以把面板底色当成渐变的一站，高光淡入到它上面。
                // 再叠 Web 版 .topbar 的 118deg 青色斜光。
                Brush.linearGradient(
                    colors = listOf(
                        MachineSkin.PanelHighlightStart,
                        MachineSkin.PanelHighlightEnd,
                        MachineSkin.Panel,
                    ),
                ),
                RoundedCornerShape(8.dp),
            )
            .skinBorder()
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        /* ---- 状态指示：8px 灯珠 + 蚀刻灰文字 ----
         *
         * 照 Web 版 .status / .status::before 的四态映射（App.tsx:220 STATUS_TEXT）：
         *   待机 idle    → 暗底座 #2a2320，不发光      「待机」
         *   就绪 ready   → 琥珀 #ffb020 + 外发光        「就绪」
         *   运行 running → 亮绿 #3bf08a + 强外发光      「运行中」
         *   暂停 paused  → 暗绿 #238636 + 呼吸闪烁      「已暂停」
         *   错误 error   → 红   #e5484d + 外发光        「出错」
         * 颜色只给**灯珠**、文字始终是蚀刻灰 —— 一眼看到的是「灯」，
         * 不会变成一块彩色标签。灯珠用 radial 渐变做出玻璃珠的通透感。
         */
        /* 六态灯色，逐条对应 Web 版 .status-* 配色（灯只有一个颜色通道，
           暂停必须与「在跑」和「断电」都分得开，所以取暗绿）：
             error   → 红   #e5484d
             paused  → 暗绿 #238636（通电着但停住了，不是断电）
             running → 亮绿 #3bf08a
             ready   → 琥珀 #ffb020（**已载入、未通电 = 关机**）
             idle    → 暗底座 #2a2320（没载入任何机器）

           running 的语义必须是「已通电且在跑」：控制器若把「已载入」当成「在跑」，
           关机后仍传出 true，这里就会走到亮绿分支
           （控制器 isRunning 已纳入通电判断，见 EmulatorController 注释）；
           本组件再补一道 powered 兜底，保证「未通电」不可能落在绿/暗绿分支上。 */
        val dotColor = when {
            statusIsError -> Color(0xFFE5484D)
            /* 未通电优先于一切「运行态」颜色：关机就是琥珀就绪。 */
            !powered && hasMachine -> Color(0xFFFFB020)
            !powered -> Color(0xFF2A2320)
            paused -> Color(0xFF238636)
            running -> Color(0xFF3BF08A)
            statusNote.isNotEmpty() -> Color(0xFFFFB020)   // 加载中
            else -> Color(0xFF2A2320)                       // 待机：暗底座
        }
        val dotGlow = when {
            statusIsError -> Color(0xE5E5484D)
            !powered -> Color(0xB2FFB020)                   // 关机 = ready，琥珀 + 外发光（app.css:447）
            paused -> Color(0x8C238636)
            running -> Color(0xB23BF08A)
            statusNote.isNotEmpty() -> Color(0xB2FFB020)
            else -> Color.Transparent
        }

        /* ---- 品牌 logo ---- 照 Web 版 `.brand-mark`：18×18、圆角 4、cover ---- */
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.brand_mark),
            contentDescription = null,
            modifier = Modifier
                .size(18.dp)
                .clip(RoundedCornerShape(4.dp)),
            contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        )
        /* ---- 8 位点阵霓虹标题 ---- 照 Web 版 .brand-name
         *
         * Web 版用的是 Press Start 2P 点阵字体 + 霓虹配色：
         *   color: #00e5ff（霓虹青）
         *   text-shadow: 2px 2px 0 #ff2d95（洋红错位影） + 0 0 10px rgba(0,229,255,.5)（青色晕光）
         *   字号 16px、字重 400、letter-spacing 0
         * 字体文件已从 Web 版 public/fonts 转成 TTF 放进 assets，
         * 保证字形与 Web 版**完全一致**（不是找个像的替代）。
         */
        Text(
            text = "Ember FC",
            color = Color(0xFF00E5FF),
            fontFamily = brandFont?.let { androidx.compose.ui.text.font.FontFamily(it) },
            /* 用 11sp 而不是 Web 的 16px：那边顶栏同时有 logo+标题+版本号+机型+帧率
             * 且整条高 44px；安卓顶栏还塞了状态灯、手柄、键盘、关于等，
             * 同样 16sp 就显得过重。11sp 约 Web 的 69%，
             * 点阵字体笔画粗，缩到这个尺寸仍清晰。 */
            fontSize = 11.sp,
            fontWeight = FontWeight.Normal,
            letterSpacing = 0.sp,
            /* 洋红错位影：2px 2px、不带模糊（CSS 的 `2px 2px 0 #ff2d95`）。
               2px 正好是一个点阵块（16px 字号的 1/8），所以影子和字格对齐，
               不会糊成一片。Compose 的 Shadow 只支持单层，青色晕光
               用下面那层额外的 glow Text 补。 */
            style = androidx.compose.ui.text.TextStyle(
                shadow = androidx.compose.ui.graphics.Shadow(
                    color = Color(0xFFFF2D95),
                    offset = Offset(2f, 2f),
                    blurRadius = 0f,
                ),
            ),
            maxLines = 1,
        )
        /* ---- 学习机徽标（照 Web 版 App.tsx:887 `.tag-learn`）----
         *
         * 学习机机型标题栏有学习机标志，游戏机型没有。
         * Web 版结构（.brand 内部，紧跟标题）：
         *   <span class="tag-learn" title="学习机">
         *     <span class="lbl-full">学习机</span>          ← 宽屏显示
         *     <svg 12×12 viewBox 0 0 16 16 class="lbl-icon"> ← ≤640px 只显这个
         *   </span>
         * 配色：color #d29922（--warning）、border #9e6a03（--warning-deep）、
         *       background #3d2b00（--tag-learn-bg）、圆角 8px、11px（窄屏 10px）。
         *
         * 安卓手机屏本来就窄，按 Web 版 ≤640px 断点的口径：**只画 12dp 图标**，
         * 不写「学习机」三个字 —— 顶栏已经挤了状态灯/帧率/三颗按键，
         * 再塞三个汉字会把它推成一团。图标本身已经是键盘形状（和顶栏键盘键同款路径），
         * 加上琥珀色描边，跟「游戏」状态一眼能分开。
         *
         * 位置：夹在标题与状态灯之间 —— Web 版它就在 .brand 末尾、
         * 状态灯所属的 .topbar-right 之前，顺序完全一致。 */
        if (learningMachine) {
            LearningMachineTag()
        }
        /* 状态点必须在标题**后面**：Web 版 .topbar-right 里状态点是**右侧区第一个**
         * 元素（App.tsx:908），左边是 .brand（logo + 标题 + 版本号）。 */
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .drawBehind {
                        /* 外发光：box-shadow 0 0 9px 的等价做法，同色大半径柔光。
                           圆心必须显式给（Unspecified 会退回几何中心且半径推断失败）。 */
                        if (dotGlow != Color.Transparent) {
                            val c = androidx.compose.ui.geometry.Offset(this.size.width / 2f, this.size.height / 2f)
                            drawCircle(
                                brush = Brush.radialGradient(
                                    listOf(dotGlow, Color.Transparent),
                                    center = c,
                                    radius = this.size.minDimension * 1.6f,
                                ),
                                radius = this.size.minDimension * 1.6f,
                                center = c,
                            )
                        }
                    }
                    .clip(RoundedCornerShape(50))
                    /* 灯珠本体：左上高光的球面感（inset 0 0 2px #fff 的等价做法）。 */
                    .background(
                        Brush.radialGradient(
                            0f to Color.White.copy(alpha = 0.55f),
                            0.35f to dotColor,
                            1f to dotColor.copy(alpha = 0.85f),
                        ),
                    ),
            )
            /* 顶栏只留灯珠、不要「待机/就绪/运行中」这些文字（顶栏太挤），
               状态文字改到控制面板里（onStateNote）显示。 */
        }

        /* **标题栏不要显示机型名字**。
         * 机型信息在「机型」面板里选、在软驱面板的盘名上也能看到，
         * 顶栏只承担「品牌 + 状态 + 帧率 + 三个操作入口」，不重复表达。
         * 所以机型名整段移除，只保留状态提示（错误/就绪这类瞬时信息），
         * 且它自己撑满剩余宽度。 */
        if (statusNote.isNotEmpty()) {
            /* 错误态可点：弹窗显示完整原文，并给出「知道了」清除按钮
             * （单行 Ellipsis 截断会让长错误只剩「内核错…」，看不到真实原因）。
             * 「知道了」调 onDismissError 把 lastError 清掉 ——
             * lastError 无人清除的话，一次偶发错误会让红灯永久点亮。
             */
            Text(
                text = statusNote,
                color = if (statusIsError) MachineSkin.Warn else MachineSkin.Etch,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (statusIsError) {
                            Modifier.clickable { showError = true }
                        } else {
                            Modifier
                        },
                    ),
            )
            if (statusIsError && showError) {
                AlertDialog(
                    onDismissRequest = {
                        showError = false
                        onDismissError()
                    },
                    title = { Text("核心错误", fontSize = 15.sp) },
                    text = {
                        /* 完整原文，不截断、可滚动 —— 查问题时这行字就是全部线索。 */
                        Text(
                            text = statusNote,
                            fontSize = 12.sp,
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showError = false
                            onDismissError()
                        }) { Text("知道了") }
                    },
                )
            }
        } else {
            /* 没有提示时补一个 Spacer 吃掉剩余宽度，
               把帧率读数顶到右边（原机型名就占在这个位置）。 */
            Spacer(Modifier.weight(1f))
        }
        /* 帧率读数：照 Web 版 App.tsx 用七段数码管。
         *
         * Web 版是 <Seg value={fps.toFixed(1).padStart(4,'0')} dimLeadingZero green className="seg-sm" />
         * 加一个「帧率」文字标签 —— 补零定长（9.9→09.9、60.0→60.0），
         * 帧率变化时读数宽度不变，顶栏里其他元素不会左右跳（数码管字体）。
         */
        /* 窄屏（< 400dp）不渲染帧率读数 —— 与 Web 版手机断点
         * `.fps { display: none }`（app.css:857，省 41px）同一口径。
         * 顶栏挤不下时，帧率是最该让位的：画面里已有需要时才看的读数，
         * 而「关于」按钮要保证文字可见。 */
        if (!compactBar) {
            if (running) {
                SegDisplay(
                    value = "%.1f".format(fps).padStart(4, '0'),
                    unit = "FPS",
                )
            } else {
                Text(
                    text = "—",
                    color = MachineSkin.TextMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }
        }
        /* 键盘开关 —— **只在学习机机型出现**。
         *
         * 非学习机机型顶栏不出现键盘图标。Web 版条件（App.tsx:983）：
         *     {state.isLearningMachine && kbCapable && (...)}
         * 两个条件取与：
         *   · isLearningMachine —— 核心 `keyboardIsMachineInput()` 为真
         *   · kbCapable         —— 设备有触控（手机/平板）
         * Web 版注释原文：「虚拟键盘开关：只在学习机机型出现（FC 卡带没有键盘）」。
         * 同一个条件也用在第 1420 行那个"显示虚拟键盘"的设置项上，两处口径一致。
         *
         * 安卓这边 kbCapable 恒为真 —— 它本来就是「有没有触屏」，手机必然有。
         * 所以真正起作用的只有 learningMachine，直接用上面那个同源参数
         * （同样来自 controller.isLearningMachine，走 learnUi 轮询 State），
         * 不另起一套判定，避免两处口径漂移。
         *
         * 为什么不能只隐藏按钮、把开关留在别处：FC 卡带载入的机器根本没接键盘输入，
         * 开关开着也是空转；而且功能键栏（Esc/Tab/Ctrl）是以 keyboardOn 为显隐前提的，
         * 留着按钮就能在非学习机上开出一条毫无作用的栏。
         * 这里连按钮一起不渲染，功能键栏自然也不会被打开。
         *
         * 切换机型时（学习机 → 卡带）若原本开着键盘，必须顺手关掉：
         * keyboardOn 是 Activity 层的独立状态，不会因为按钮消失自动归零，
         * 否则用户换到游戏后功能键栏还挂着 —— 所以这里用 LaunchedEffect 兜住。 */
        LaunchedEffect(learningMachine) {
            if (!learningMachine) {
                onForceKeyboardOff()
            }
        }
        if (learningMachine) {
            TopBarChip(
                /* 有 icon 时 label 不再渲染（顶栏只留图标）。
                   仍传非空串是为将来恢复文字留口子，也方便无障碍读屏取名字。 */
                label = if (keyboardOn) "收起键盘" else "键盘",
                active = keyboardOn,
                onClick = onToggleKeyboard,
                icon = TopBarIcon.Keyboard,
                showLabel = showChipLabel,
            )
        }
        // 关于：最右侧固定入口。
        /* 手柄开关放在键盘左边，与 Web 版顶栏 topbar-pad / topbar-kb 相邻的顺序一致。 */
        TopBarChip(
            label = if (padOn) "收起手柄" else "手柄",
            active = padOn,
            onClick = onTogglePad,
            icon = TopBarIcon.Gamepad,
            showLabel = showChipLabel,
        )
        /* 全屏：放在「关于」前面。 */
        TopBarChip(
            label = if (fullscreenOn) "退出全屏" else "全屏",
            active = fullscreenOn,
            onClick = onToggleFullscreen,
            icon = TopBarIcon.Fullscreen,
            showLabel = showChipLabel,
        )
        /* 「关于」在 Web 版顶栏没有对应按钮（那边藏在底栏 info），
           所以不给它画图标，保持纯文字，免得凭空发明一个 Web 版不存在的图形。 */
        TopBarChip(label = "关于", active = false, onClick = onAbout, secondary = true)
    }
    }   // BoxWithConstraints
}

/**
 * 学习机徽标 —— 照 Web 版 `.tag-learn`（app.css:367）。
 *
 * 只在**核心判定为学习机**时出现（`keyboardIsMachineInput()`），
 * 载入 FC 卡带/游戏时整块不渲染，所以「有标志=学习机、没标志=游戏」一眼可辨。
 *
 * 视觉参数逐条对应：
 *   color      #d29922  ← var(--warning)
 *   border     #9e6a03  ← var(--warning-deep)，1px
 *   background #3d2b00  ← var(--tag-learn-bg)
 *   radius     8px      ← 圆角 8dp 在 12dp 高的图标上其实已接近胶囊，
 *                          照抄会让圆角吃掉描边转角，所以取 4dp（比例换算，见下）
 *   图标       12×12    ← Web 版窄屏就是这个尺寸（.lbl-icon.topbar-glyph）
 *
 * 内边距：Web 版窄屏 `padding: 0 4px`，这里同样 0 纵 4dp 横，
 * 让琥珀色描边在图标两侧各留一点呼吸，看起来像个小铭牌而不是贴纸。
 */
@Composable
private fun LearningMachineTag() {
    val ink = Color(0xFFD29922)          // --warning
    val edge = Color(0xFF9E6A03)         // --warning-deep
    val fill = Color(0xFF3D2B00)         // --tag-learn-bg
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(fill)
            .border(1.dp, edge, RoundedCornerShape(4.dp))
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        /* 键盘图标 —— 路径与顶栏「键盘」键完全同款
           （Web 版 .tag-learn 里嵌的就是同一个 SVG）：
             外框 rect x=1.3 y=3.8 w=13.4 h=8.4 rx=1.4，strokeWidth 1.5
             触点 M4 6.3h1 … 两行 + 空格键 M5.4 10.5h5.2，strokeWidth 1.3 圆头
           viewBox 16×16 → 画布 12dp，所以 k = 12/16 = 0.75。 */
        Canvas(modifier = Modifier.size(12.dp)) {
            val k = size.width / 16f
            fun p(x: Float, y: Float) = Offset(x * k, y * k)
            drawRoundRect(
                color = ink,
                topLeft = p(1.3f, 3.8f),
                size = Size(13.4f * k, 8.4f * k),
                cornerRadius = CornerRadius(1.4f * k),
                style = Stroke(width = 1.5f * k),
            )
            val dots = listOf(
                4f to 6.3f, 6.7f to 6.3f, 9.4f to 6.3f, 12f to 6.3f,
                4f to 8.5f, 6.7f to 8.5f, 9.4f to 8.5f, 12f to 8.5f,
            )
            for ((x, y) in dots) {
                drawLine(ink, p(x, y), p(x + 1f, y), strokeWidth = 1.3f * k, cap = StrokeCap.Round)
            }
            /* 空格键：M5.4 10.5h5.2 → 横跨到 10.6 */
            drawLine(
                color = ink,
                start = p(5.4f, 10.5f),
                end = p(10.6f, 10.5f),
                strokeWidth = 1.3f * k,
                cap = StrokeCap.Round,
            )
        }
    }
}

/** 顶栏按钮可用的图标。 */
internal enum class TopBarIcon { Gamepad, Keyboard, Fullscreen }

/**
 * 顶栏右侧小按钮（手柄 / 键盘 / 关于）。
 *
 * 三个按钮在 Web 版里分属两套观感（不能做成同一种"半透明胶囊"）：
 *
 *   · 手柄 (.topbar-pad) / 键盘 (.topbar-kb)
 *       是**实体键帽**：padding 3px 9px、font-size 12px、font-weight 600、
 *       字距 0.3px、色 var(--etch)、背景 var(--key-bg)、
 *       1px var(--key-border) 边框 + **2px var(--key-edge) 底边**、
 *       radius 2px、inset 0 1px 0 rgba(255,255,255,.12) 顶部内高光。
 *       按下：translateY(1px) 且**底边从 2px 收到 1px** ——
 *       这是键帽"压下去"的关键，只位移不收边看起来像整体滑动。
 *
 *   · 关于 (.topbar-about)
 *       是**透明描边小钮**：padding 3px 10px、font-size 12px、常规字重、
 *       背景 transparent、1px var(--border) 边框、radius 6px。
 *       它没有键帽质感 —— 因为是次要入口，不该跟功能键抢重量。
 *
 * 尺寸按 Web 版的 3px 9px / 3px 10px 换算成 dp。
 *
 * @param secondary true = 「关于」这类透明描边钮（无键帽质感）
 */
@Composable
internal fun TopBarChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    icon: TopBarIcon? = null,
    secondary: Boolean = false,
    /* 有图标时是否连文字一起显示。顶栏宽度够（横屏）就显示「图标+文字」，
       挤不下就只留图标（照 Web 版 app.css 的 .lbl-full / .lbl-icon 断点切换）。 */
    showLabel: Boolean = false,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var pressed by remember { mutableStateOf(false) }
    val shape = if (secondary) RoundedCornerShape(6.dp) else RoundedCornerShape(2.dp)

    Row(
        modifier = Modifier
            .offset(y = if (pressed && !secondary) 1.dp else 0.dp)
            .then(
                if (secondary) {
                    /* 关于：透明底 + 1px 描边，没有键帽的三层结构。 */
                    Modifier
                        .clip(shape)
                        .border(1.dp, MachineSkin.BorderSide, shape)
                        .clickable { UiSfx.click(context); onClick() }
                } else {
                    /* 手柄 / 键盘：完整键帽。
                       这里不走通用 keycap 修饰符 —— 那个是全局按键用的
                       （底边 3px），Web 版顶栏这两个键**底边是 2px**，
                       尺寸更薄，专门给顶栏这种紧凑位置用。 */
                    Modifier
                        .clip(shape)
                        /* 背景分两路写：激活态是强调色半透明（.on 的
                           background: var(--accent-hover-a12)），非激活是键帽渐变。
                           if/else 两个分支返回不同类型（Color vs Brush）会让
                           Modifier.background 的重载无法解析，必须拆开。 */
                        .then(
                            if (active) {
                                Modifier.background(MachineSkin.Accent.copy(alpha = 0.12f), shape)
                            } else {
                                Modifier.background(
                                    Brush.verticalGradient(
                                        listOf(MachineSkin.KeyTop, MachineSkin.KeyBottom),
                                    ),
                                    shape,
                                )
                            },
                        )
                        .border(1.dp, if (active) MachineSkin.Accent else MachineSkin.KeyBorder, shape)
                        .drawBehind {
                            /* 底边 2px 实体边；按下时收到 1px（.topbar-pad:active
                               { border-bottom-width: 1px }）。 */
                            val edgeBottom = if (pressed) 1.dp.toPx() else 2.dp.toPx()
                            drawRect(
                                color = if (active) MachineSkin.Accent.copy(alpha = 0.8f)
                                        else MachineSkin.KeyEdge,
                                topLeft = Offset(0f, this.size.height - edgeBottom),
                                size = Size(this.size.width, edgeBottom),
                            )
                            /* 顶部 1px 内高光（inset 0 1px 0 rgba(255,255,255,.12)）。 */
                            drawRect(
                                color = Color(0x1FFFFFFF),
                                topLeft = Offset.Zero,
                                size = Size(this.size.width, 1.dp.toPx()),
                            )
                        }
                        .pointerInput(active) {
                            detectTapGestures(
                                onPress = {
                                    pressed = true
                                    tryAwaitRelease()
                                    pressed = false
                                },
                                onTap = { UiSfx.click(context); onClick() },
                            )
                        }
                },
            )
            /* 顶栏键盘和手柄只需要图标，不需要文字。
             * 照 Web 版手机断点（app.css:876 `.topbar-pad, .topbar-kb`）：
             *   width: 32px; padding: 0; display:inline-flex; 居中
             * 也就是**固定方形、内边距清零、图标居中** —— 文字在那边由
             * `.lbl-full { display:none }` 整段隐藏，不参与布局。
             *
             * 安卓这里同样处理：
             *   · 有图标（手柄/键盘）→ size(32dp) 方形、padding 0、内容居中。
             *     尺寸写死而不是靠 padding 撑，是因为去掉文字后没有内容宽度了，
             *     再用 padding 撑出来的方块会随图标大小浮动，两颗按钮可能不等大。
             *   · 无图标（关于）→ 保留原来的 padding，它是纯文字钮。
             * 方形 32dp 同时解决了高度（比 23dp 还高，触控更准），
             * 去掉文字后横向也更省空间。 */
            .then(
                if (icon != null && !showLabel) {
                    Modifier.size(32.dp)
                } else {
                    /* 给「关于」一个保底宽度（40dp ≈ 两个字「关于」+ 左右各 6dp 内边距），
                     * 宽度再紧也不让它被压到看不见字。 */
                    Modifier
                        .widthIn(min = 40.dp)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        /* 有图标：方形按钮里只有一颗图标，居中即可，不需要间距。
           无图标（关于）：纯文字钮，保持原来的自然排布。 */
        horizontalArrangement = if (icon != null && !showLabel) Arrangement.Center else Arrangement.spacedBy(3.dp),
    ) {
        if (icon != null) {
            TopBarIconGlyph(
                icon = icon,
                tint = if (active) MachineSkin.Accent else MachineSkin.Etch,
            )
            if (showLabel) {
                Text(
                    text = label,
                    color = if (active) MachineSkin.Accent else MachineSkin.Etch,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.3.sp,
                    lineHeight = 14.sp,
                    maxLines = 1,
                )
            }
            /* 顶栏键盘和手柄只需要图标，不需要文字。
             * 这里**直接不渲染 Text**，而不是把它的 visibility/alpha 隐藏 ——
             * 隐藏仍会让它参与测量，32dp 方块里塞一个 11sp 的「收起」
             * （约 22dp 宽）会把图标挤到左侧、按钮看着是偏的。
             * 不参与布局才是真的「只有图标」。
             *
             * 状态仍然可辨：激活时图标与边框走强调色（Accent），
             * 未激活是蚀刻灰 —— 与 Web 版 `.topbar-pad.on` 同一套表达，
             * 去掉文字不会损失「开/关」的可见性。
             */
        } else {
            /* 关于：纯文字钮，参数保持原样（Web 版顶栏本来就没有这个按钮）。 */
            Text(
                text = label,
                /* 未激活用 --etch（蚀刻灰），不是高亮白 —— 之前用 TextPrimary
                   比 Web 版亮一档，三个按钮抢眼。 */
                color = if (active) MachineSkin.Accent else MachineSkin.Etch,
                fontSize = 11.sp,
                fontWeight = if (secondary) FontWeight.Normal else FontWeight.SemiBold,
                letterSpacing = if (secondary) 0.sp else 0.3.sp,
                /* lineHeight 显式给 1.27 倍（14sp）：不给会被默认行高撑到 15~16sp，
                   压到 1.0 倍（11sp）又会让字贴着行盒上下沿、视觉上发扁。 */
                lineHeight = 14.sp,
                maxLines = 1,
                /* 顶栏宽度不够时，纯文字的「关于」钮是唯一没有最小尺寸的元素，
                 * 会被 Row 压到 2 个字都放不下。给文字本身设软换行关闭 +
                 * 按钮外壳设最小宽度（见上面 Modifier.widthIn），
                 * 这样它至少能完整显示「关于」两个字。 */
                softWrap = false,
                overflow = TextOverflow.Visible,
            )
        }
    }
}

/**
 * 按 Web 版 SVG 的 16×16 viewBox 路径绘制图标。
 *
 * 原 SVG 用的是 `fill="none" stroke="currentColor" strokeWidth="1.4"` 这类描边画法，
 * Compose 的 Canvas 没有「描边路径」的现成 API，所以用 PathEffect 之外的办法：
 * 直接以 drawPath 的 Stroke 样式描边，线宽按 16→9 的比例缩到 0.79dp（k = 画布宽/16，改尺寸自动跟随）。
 */
@Composable
private fun TopBarIconGlyph(icon: TopBarIcon, tint: Color) {
    /* 顶栏手柄/键盘只要图标、不要文字。
     * 去掉文字后按钮变成 32dp 方形（Web 版手机断点 width:32px），
     * 图标就成了唯一内容 —— 11dp 放在 32dp 里四周各留 10dp，看着空旷发虚。
     * Web 版那边按钮文字隐藏、图标走 `.topbar-glyph` 的 14×14：
     *   按钮 32px、图标 14px，占比 43.75%。
     * 安卓按同一比例取 32dp × 43.75% ≈ 14dp，两边视觉重量一致。
     */
    Canvas(modifier = Modifier.size(14.dp)) {
        val k = size.width / 16f          // SVG 是 16×16，换算成当前画布比例
        val stroke = 1.4f * k
        fun p(x: Float, y: Float) = Offset(x * k, y * k)

        when (icon) {
            /* 手柄 —— 照抄 App.tsx:958 的路径：
               外壳 M4.6 3.4h6.8c1.5 0 2.1 1 2.3 2.4l.7 4.2c.2 1.4-.5 2.2-1.5 2.2
                    -.8 0-1.2-.4-1.7-1.1l-.7-1c-.3-.4-.6-.5-1-.5H6.5c-.4 0-.7.1-1 .5
                    l-.7 1c-.5.7-.9 1.1-1.7 1.1-1 0-1.7-.8-1.5-2.2l.7-4.2C2.5 4.4 3.1 3.4 4.6 3.4Z */
            TopBarIcon.Gamepad -> {
                val body = Path().apply {
                    moveTo(4.6f * k, 3.4f * k)
                    lineTo(11.4f * k, 3.4f * k)
                    cubicTo(12.9f * k, 3.4f * k, 13.5f * k, 4.4f * k, 13.7f * k, 5.8f * k)
                    lineTo(14.4f * k, 10.0f * k)
                    cubicTo(14.6f * k, 11.4f * k, 13.9f * k, 12.2f * k, 12.9f * k, 12.2f * k)
                    cubicTo(12.1f * k, 12.2f * k, 11.7f * k, 11.8f * k, 11.2f * k, 11.1f * k)
                    lineTo(10.5f * k, 10.1f * k)
                    cubicTo(10.2f * k, 9.7f * k, 9.9f * k, 9.6f * k, 9.5f * k, 9.6f * k)
                    lineTo(6.5f * k, 9.6f * k)
                    cubicTo(6.1f * k, 9.6f * k, 5.8f * k, 9.7f * k, 5.5f * k, 10.1f * k)
                    lineTo(4.8f * k, 11.1f * k)
                    cubicTo(4.3f * k, 11.8f * k, 3.9f * k, 12.2f * k, 3.1f * k, 12.2f * k)
                    cubicTo(2.1f * k, 12.2f * k, 1.4f * k, 11.4f * k, 1.6f * k, 10.0f * k)
                    lineTo(2.3f * k, 5.8f * k)
                    cubicTo(2.5f * k, 4.4f * k, 3.1f * k, 3.4f * k, 4.6f * k, 3.4f * k)
                    close()
                }
                drawPath(body, tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
                /* 十字键横杠 M5.5 6.2h1.5 / M9 6.2h1.5 */
                drawLine(tint, p(5.5f, 6.2f), p(7.0f, 6.2f), strokeWidth = 1.2f * k, cap = StrokeCap.Round)
                drawLine(tint, p(9.0f, 6.2f), p(10.5f, 6.2f), strokeWidth = 1.2f * k, cap = StrokeCap.Round)
                /* 两个功能键：cx 6 / 10、cy 8.5、r 0.8（实心） */
                drawCircle(tint, radius = 0.8f * k, center = p(6f, 8.5f))
                drawCircle(tint, radius = 0.8f * k, center = p(10f, 8.5f))
            }

            /* 键盘 —— 照抄 App.tsx:1000 的路径：
               外框 rect x=1.3 y=3.8 w=13.4 h=8.4 rx=1.4
               触点 M4 6.3h1 M6.7 6.3h1 M9.4 6.3h1 M12 6.3h.1
                    M4 8.5h1 M6.7 8.5h1 M9.4 8.5h1 M12 8.5h.1
                    M5.4 10.5h5.2（空格键） */
            TopBarIcon.Keyboard -> {
                drawRoundRect(
                    color = tint,
                    topLeft = p(1.3f, 3.8f),
                    size = Size(13.4f * k, 8.4f * k),
                    cornerRadius = CornerRadius(1.4f * k),
                    style = Stroke(width = 1.5f * k),
                )
                val dots = listOf(
                    4f to 6.3f, 6.7f to 6.3f, 9.4f to 6.3f, 12f to 6.3f,
                    4f to 8.5f, 6.7f to 8.5f, 9.4f to 8.5f, 12f to 8.5f,
                )
                for ((dx, dy) in dots) {
                    drawLine(tint, p(dx, dy), p(dx + 1.0f, dy), strokeWidth = 1.3f * k, cap = StrokeCap.Round)
                }
                /* 空格键：最后一行的长条 */
                drawLine(tint, p(5.4f, 10.5f), p(10.6f, 10.5f), strokeWidth = 1.3f * k, cap = StrokeCap.Round)
            }

            /* 全屏 —— 四角展开框（照 v97 反编译出来的路径）：
               左上 (2.5,6)→(2.5,2.5)→(6,2.5)
               右上 (10,2.5)→(13.5,2.5)→(13.5,6)
               左下 (2.5,10)→(2.5,13.5)→(6,13.5)
               右下 (10,13.5)→(13.5,13.5)→(13.5,10)，线宽 1.5、圆头。 */
            TopBarIcon.Fullscreen -> {
                val sw = 1.5f * k
                drawLine(tint, p(2.5f, 6.0f), p(2.5f, 2.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(2.5f, 2.5f), p(6.0f, 2.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(10.0f, 2.5f), p(13.5f, 2.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(13.5f, 2.5f), p(13.5f, 6.0f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(2.5f, 10.0f), p(2.5f, 13.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(2.5f, 13.5f), p(6.0f, 13.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(10.0f, 13.5f), p(13.5f, 13.5f), strokeWidth = sw, cap = StrokeCap.Round)
                drawLine(tint, p(13.5f, 13.5f), p(13.5f, 10.0f), strokeWidth = sw, cap = StrokeCap.Round)
            }

        }
    }
}



/**
 * 功能键栏：Esc / Tab / Ctrl / 方向键 / Enter。
 *
 * 为什么必须有：系统输入法**根本不发** Escape、Tab、Ctrl、Alt 这些键
 * （Web 版注释里已记录过同一问题），而学习机系统里退出、取消、Ctrl+C 中断
 * 全要用它们。这一排直接走核心的真实键位表，绕开输入法。
 *
 * 只在键盘开关打开时出现 —— Esc 服务于打字场景，那时候键盘本来就是开的，
 * 关着的时候不占画面高度（与 Web 版 .func-keybar 同规则）。
 */
@Composable
internal fun FuncKeyBar(
    heldModifiers: Set<String>,
    onTap: (String) -> Unit,
    onToggleModifier: (String) -> Unit,
    /** 系统输入法（手机软键盘）当前是否弹出 —— 只影响右端那颗键的语义，不影响显隐。 */
    imeOn: Boolean = false,
    /** 切换系统输入法。**只翻 IME**，不动整排功能键栏（照 Web 版 setImeOpen）。 */
    onToggleIme: () -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val keys = listOf(
        Triple("Escape", "Esc", false),
        Triple("Tab", "Tab", false),
        Triple("ControlLeft", "Ctrl", true),
        Triple("AltLeft", "Alt", true),
        Triple("ArrowLeft", "←", false),
        Triple("ArrowUp", "↑", false),
        Triple("ArrowDown", "↓", false),
        Triple("ArrowRight", "→", false),
        Triple("Enter", "⏎", false),
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .floatingCard(radius = 8.dp)
            .background(MachineSkin.Panel, RoundedCornerShape(8.dp))
            .skinBorder()
            .padding(horizontal = 4.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for ((code, label, isModifier) in keys) {
            val held = isModifier && code in heldModifiers
            /* 功能键也是一排实体键帽 —— 用同一套 keycap，视觉上跟顶栏/面板键一致。
               Ctrl / Alt 这类「按住生效」的修饰键，选中时叠一层强调色，
               并且键帽保持「按下」的凹陷形态（pressed=true），
               表达「这个键正被按住」而不是普通点击。 */
            Box(
                modifier = Modifier
                    .weight(1f)
                    .keycap(pressed = held, radius = 5.dp)
                    .then(
                        if (held) {
                            Modifier.background(
                                MachineSkin.Accent.copy(alpha = 0.25f),
                                RoundedCornerShape(5.dp),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .clickable {
                        UiSfx.click(context)
                        if (isModifier) onToggleModifier(code) else onTap(code)
                    }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (held) MachineSkin.Accent else MachineSkin.TextPrimary,
                    fontSize = if (code.startsWith("Arrow") || code == "Enter") 14.sp else 11.sp,
                    maxLines = 1,
                )
            }
        }
        /*
         * 右端那颗键 = 「呼出 / 折叠手机键盘」。手指已经在这一排上了，就地放一个。
         * 照 Web 版 App.tsx:1520-1552：只翻系统输入法（setImeOpen），**整排功能键栏留着**；
         * 图标是「键盘 + 向上箭头」（viewBox 0 0 16 16）：
         *   箭头 M8 1.2 L11.4 4.6 / M8 1.2 L4.6 4.6 / M8 1.2 V7.4
         *   外框 rect 1.4,8.6 13.2×6.2 rx1.3；触点 M4 11.2 H5.2 / M7.4 11.2 H8.6 / M10.8 11.2 H12
         * 颜色不随状态变（键盘弹出即遮住，变色无意义），用 TextMuted；
         * 宽度照 Web 版 flex: 0 0 30px，固定窄宽。
         */
        Box(
            modifier = Modifier
                .width(30.dp)
                .clip(RoundedCornerShape(5.dp))
                .clickable { UiSfx.click(context); onToggleIme() }
                .padding(vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.size(14.dp)) {
                val col = MachineSkin.TextMuted
                val k = size.width / 16f
                fun p(x: Float, y: Float) = Offset(x * k, y * k)
                /* ---- 上半：向上箭头（strokeWidth 1.6，圆头圆角）---- */
                val arrowW = 1.6f * k
                drawLine(col, p(8f, 1.2f), p(11.4f, 4.6f), arrowW, StrokeCap.Round)   // 右斜
                drawLine(col, p(8f, 1.2f), p(4.6f, 4.6f), arrowW, StrokeCap.Round)    // 左斜
                drawLine(col, p(8f, 1.2f), p(8f, 7.4f), arrowW, StrokeCap.Round)      // 竖干
                /* ---- 下半：键盘外框（rect 1.4,8.6 13.2×6.2 rx1.3，stroke 1.4）---- */
                drawRoundRect(
                    color = col,
                    topLeft = p(1.4f, 8.6f),
                    size = Size(13.2f * k, 6.2f * k),
                    cornerRadius = CornerRadius(1.3f * k),
                    style = Stroke(width = 1.4f * k),
                )
                /* 三个触点（stroke 1.1，圆头）：4→5.2 / 7.4→8.6 / 10.8→12，y=11.2 */
                val dotW = 1.1f * k
                drawLine(col, p(4f, 11.2f), p(5.2f, 11.2f), dotW, StrokeCap.Round)
                drawLine(col, p(7.4f, 11.2f), p(8.6f, 11.2f), dotW, StrokeCap.Round)
                drawLine(col, p(10.8f, 11.2f), p(12f, 11.2f), dotW, StrokeCap.Round)
            }
        }
    }
}

/**
 * 底栏 —— 屏幕最下方一条悬浮铭牌，排操作提示文案（对应 Web 版 .bottombar）。
 *
 * 与 Web 版的差异：
 *   · Web 底栏右端有「面板」收起/展开按钮；安卓的控制面板常驻在画面下方/右侧，
 *     没有收起这回事，所以这里不放按钮，整条拿来写提示文案。
 *   · 文案按**安卓端**的真实操作写（触屏手柄、外接键盘、鼠标），不照搬 Web 的。
 *
 * 竖屏与横屏都显示。横屏时面板在右、画面在左，底栏横贯整屏下方把整页收口，
 * 与顶栏上下呼应。
 *
 * 提示项按当前状态动态取舍 —— 没开的输入方式不列进去：
 *   · 开了触屏手柄 → 提示手柄已开（键位就在手柄上，不用逐键列）
 *   · 学习机机型 → 提示键盘直通（方向键 / Z / X / Enter 同时映射手柄）
 *   · 其余情况 → 一条常驻提示，说明手柄入口在顶栏
 */
@Composable
internal fun BottomHintBar(
    padOn: Boolean,
    learningMachine: Boolean,
    modifier: Modifier = Modifier,
) {
    val hints: List<String> = buildList {
        if (padOn) add("触屏手柄已开")
        if (learningMachine) add("学习机键盘直通 · 方向键 / Z / X / Enter 同时映射手柄")
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            /* 与顶栏同一套悬浮铭牌：四周留缝、圆角 8、双层外投影、顶部内高光。
               顶栏留的是上、左、右三边；底栏留左右和底边，上沿紧贴上方内容。 */
            .padding(start = 8.dp, end = 8.dp, bottom = 8.dp)
            .floatingCard(radius = 8.dp)
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        MachineSkin.PanelHighlightStart,
                        MachineSkin.PanelHighlightEnd,
                        MachineSkin.Panel,
                    ),
                ),
                RoundedCornerShape(8.dp),
            )
            .skinBorder()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        /* 文案可能超宽（横屏窄高也少见，竖屏 360dp 时两条提示加起来会超）：
           横向滚动兜底，不截断成省略号 —— 提示文案截一半等于没写。 */
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (hints.isEmpty()) {
                Text(
                    text = "触屏手柄在顶栏手柄键切换",
                    color = MachineSkin.TextMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            } else {
                for (i in hints.indices) {
                    Text(
                        text = if (i == 0) hints[i] else "· ${hints[i]}",
                        color = MachineSkin.TextMuted,
                        fontSize = 10.sp,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
