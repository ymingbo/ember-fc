package com.ymingbo.ember

import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.Paint
import java.io.OutputStream

import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * 外设面板：Modem / 软驱 / 打印机 / 磁带机。
 *
 * 软驱、打印机、磁带机的拟物机身比例都按面板可用区域 w/h 的百分比取，
 * 颜色为反编译十进制常量的精确还原。
 * FloppyPanel 的 120ms 轮询、内置软盘下拉、导入/导出 launcher 沿用原实现。
 */

private val PanelBorder = Color(0xFF3A4852)
private val LedAmber = Color(0xFFFFC857)


/** 兼容两种调用：listOf(Color) 或 listOf(Float to Color)，统一走 colorStops 重载。 */
@JvmName("vgColors")
private fun vg(colors: List<Color>): Brush = Brush.verticalGradient(colors)
@JvmName("vgStops")
private fun vg(stops: List<Pair<Float, Color>>): Brush = Brush.verticalGradient(*stops.toTypedArray())

/**
 * 凹槽内阴影（等价 CSS `inset 0 1px 2px`）。Compose 无原生 inset shadow，
 * 在底色之上、内容之下叠一条「顶边深→渐隐」的带子，clip 到形状里避免直角盖掉圆角。
 * 须写在 `.background(...)` 之后（更靠近内容），且用 drawBehind 才不会盖住子内容。
 */
private fun Modifier.insetShadowTop(
    alpha: Float = 1f,
    height: Dp,
    shape: Shape,
    color: Color = Color.Black,
): Modifier = this
    .clip(shape)
    .drawBehind {
        if (alpha <= 0f) return@drawBehind
        val h = height.toPx()
        /* 8 层递减带近似高斯模糊：高度线性递减、alpha 抛物线衰减，叠加后近边缘最深处≈alpha。 */
        val a = alpha.coerceIn(0f, 1f)
        val layers = 8
        for (i in 0 until layers) {
            val t = (i + 1f) / layers
            val layerH = h * (1f - t * 0.85f)
            val layerA = a * (1f - t) * (1f - t)
            if (layerA <= 0f) continue
            drawRect(
                color = color.copy(alpha = layerA),
                topLeft = Offset(0f, 0f),
                size = Size(size.width, layerH),
            )
        }
    }

/** 外设机身下方的说明。 */
@Composable
private fun PeripheralNote(
    text: String,
    modifier: Modifier = Modifier,
    link: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Text(
        text = text,
        modifier = if (onClick != null) modifier.clickable { onClick() } else modifier,
        color = Color(0xFFC5D3D7),
        fontSize = 12.sp,
        textDecoration = if (link) androidx.compose.ui.text.style.TextDecoration.Underline else null,
    )
}

/* ------------------------------------------------------------------ Modem */

@Composable
fun ModemPanel(
    modemUi: ModemUiState,
    logo: androidx.compose.ui.graphics.ImageBitmap?,
    onTogglePower: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // 机身：米色渐变 + 细边框 + 内高光（对应 .modem-case）。
    val caseShape = RoundedCornerShape(topStart = 7.dp, topEnd = 7.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        Text("网络", color = Color(0xFFE7EDF4), fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(bottom = 4.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                /* .modem-case 原文箱影：
                     box-shadow: inset 0 1px #f3e7c5, 0 3px 5px #0009;
                     background 是 3 段渐变（dbd0b2 → b1a78e 70% → 8f856e），
                     70% 那个色标不能丢，否则末端提前压深、整体偏灰。
                   外投影 + 上沿米白受光。 */
                .shadow(5.dp, caseShape)
                .clip(caseShape)
                .background(
                    Brush.verticalGradient(
                        0f to Color(0xFFDBD0B2),
                        0.70f to Color(0xFFB1A78E),
                        1f to Color(0xFF8F856E),
                    ),
                    caseShape,
                )
                .drawBehind {
                    /* inset 0 1px #f3e7c5：机身顶面那道受光亮线。 */
                    drawLine(
                        Color(0xFFF3E7C5),
                        Offset(1.dp.toPx(), 0.5f),
                        Offset(size.width - 1.dp.toPx(), 0.5f),
                        strokeWidth = 1f,
                    )
                }
                .border(1.dp, Color(0xFF877F6A), caseShape)
                .padding(horizontal = 6.dp, vertical = 5.dp),
        ) {
            // 品牌条（对应 .modem-brand）。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    /* .modem-brand: box-shadow: inset 0 1px #d6ccb4 —— 品牌条上沿一道浅高光，
                       否则只有纯色 + 描边，看着是块贴纸。 */
                    .background(Color(0xFFBDB39A), RoundedCornerShape(2.dp))
                    .drawBehind {
                        drawLine(
                            Color(0xFFD6CCB4),
                            Offset(0f, 0.5f),
                            Offset(size.width, 0.5f),
                            strokeWidth = 1f,
                        )
                    }
                    .border(1.dp, Color(0xFF8B816C), RoundedCornerShape(2.dp))
                    .padding(horizontal = 6.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (logo != null) {
                    Image(
                        bitmap = logo,
                        contentDescription = null,
                        modifier = Modifier.size(32.dp, 18.dp),
                    )
                }
                Text(
                    "裕兴专用调制解调器",
                    color = Color(0xFF352D23),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 7.dp),
                )
            }
            // 面板：深色渐变 + 5 个指示灯 + I/O 电源开关（对应 .modem-face）。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .background(
                        Brush.verticalGradient(listOf(Color(0xFF34362E), Color(0xFF22241F))),
                        RoundedCornerShape(4.dp),
                    )
                    /* .modem-face: box-shadow: inset 0 1px 3px #141712 ——
                       深色面板是「凹进去」的，上沿必须有内阴影，否则跟机身齐平。 */
                    .drawBehind {
                        val d = 3.dp.toPx()
                        drawRect(
                            Brush.verticalGradient(
                                0f to Color(0xFF141712),
                                1f to Color(0x00141712),
                                startY = 0f,
                                endY = d,
                            ),
                            size = Size(size.width, d),
                        )
                    }
                    .border(1.dp, Color(0xFF322D24), RoundedCornerShape(4.dp))
                    .padding(horizontal = 7.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceEvenly) {
                    ModemLamp("电源", modemUi.powered, green = true)
                    ModemLamp("拨号", modemUi.dialing, green = false)
                    ModemLamp("载波", modemUi.carrier, green = true)
                    ModemLamp("发送", modemUi.tx, green = false)
                    ModemLamp("接收", modemUi.rx, green = false)
                }
                // 电源开关：红棕上下两半，按下时上下反转（对应 .modem-switch）。
                val top = if (modemUi.powered) Color(0xFFA75541) else Color(0xFF75352C)
                val bottom = if (modemUi.powered) Color(0xFF75352C) else Color(0xFFA75541)
                Column(
                    modifier = Modifier
                        .size(28.dp, 29.dp)
                        .background(
                            Brush.verticalGradient(listOf(top, top, bottom, bottom)),
                            RoundedCornerShape(4.dp),
                        )
                        /* .modem-switch: box-shadow: 0 1px 1px #666653, inset 0 1px #bd745d ——
                           小开关也是浮起来的，上沿有一道暖红高光。 */
                        .drawBehind {
                            drawLine(
                                Color(0xFFBD745D),
                                Offset(2.dp.toPx(), 1.dp.toPx()),
                                Offset(size.width - 2.dp.toPx(), 1.dp.toPx()),
                                strokeWidth = 1f,
                            )
                        }
                        .border(2.dp, Color(0xFF131611), RoundedCornerShape(4.dp))
                        .clickable { UiSfx.get(context).toggle(!modemUi.powered); onTogglePower(!modemUi.powered) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceEvenly,
                ) {
                    Text("I", color = Color(0xFFFFF1DC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    Text("O", color = Color(0xFFFFF1DC), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        PeripheralNote(
            modemUi.status.ifEmpty { "调制解调器电源已关闭" },
            modifier = Modifier.padding(top = 4.dp, bottom = 6.dp),
        )
        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
        Row(modifier = Modifier.padding(bottom = 6.dp)) {
            PeripheralNote("上网账号注册：")
            PeripheralNote(
                "裕兴瀛海威时空复活站",
                modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) {
                    UiSfx.click(context)
                    runCatching { uriHandler.openUri("https://ms.ymingbo.cn:8764/") }
                },
                link = true,
            )
        }
    }
}

/** 调制解调器指示灯：11x6 圆角灯珠，亮时带发光（对应 .modem-lamps i）。
 *
 * 立体细节照 Web 版 NetworkModem.css:38~44（尺寸/位置不动）：
 *   灭：background #41483b + inset 0 1px 2px #121410 + 0 1px #505346（底部外高光）
 *   亮：background #a7eb7e / #ffb85a + 0 0 6px <色>8c（外发光）
 * 外发光用 Modifier.shadow（Compose 的 ambient/spot 双色），
 * 灭态的「0 1px #505346」用 drawBehind 在底边画 1px 亮线。 */
@Composable
private fun ModemLamp(label: String, on: Boolean, green: Boolean) {
    val lit = if (green) Color(0xFFA7EB7E) else Color(0xFFFFB85A)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(11.dp, 6.dp)
                .then(
                    if (on) {
                        Modifier.shadow(
                            elevation = 1.5.dp,
                            shape = RoundedCornerShape(2.dp),
                            clip = false,
                            ambientColor = lit.copy(alpha = 0.55f),
                            spotColor = lit.copy(alpha = 0.55f),
                        )
                    } else {
                        Modifier
                    },
                )
                .background(if (on) lit else Color(0xFF41483B), RoundedCornerShape(2.dp))
                .then(
                    if (on) {
                        Modifier
                    } else {
                        /* 灭态：inset 0 1px 2px #121410（顶部内影）
                           + 0 1px #505346（底边外高光 1px 亮线）。 */
                        Modifier
                            .insetShadowTop(
                                alpha = 1f,
                                height = 2.dp,
                                shape = RoundedCornerShape(2.dp),
                                color = Color(0xFF121410),
                            )
                            .drawBehind {
                                drawRect(
                                    color = Color(0xFF505346),
                                    topLeft = Offset(0f, size.height - 1f),
                                    size = Size(size.width, 1f),
                                )
                            }
                    },
                ),
        )
        Text(label, color = Color(0xFFE5DFCD), fontSize = 10.sp, modifier = Modifier.padding(top = 3.dp))
    }
}

/** Modem 面板的界面状态（阶段 5 由协议桥驱动）。 */
data class ModemUiState(
    val powered: Boolean = false,
    val dialing: Boolean = false,
    val carrier: Boolean = false,
    val tx: Boolean = false,
    val rx: Boolean = false,
    val status: String = "调制解调器电源已关闭",
)

/* ------------------------------------------------------------------ 软驱 */

data class BuiltinFloppy(
    val file: String,
    val label: String,
    val category: String,
    val machines: List<String> = emptyList(),
) {
    fun runsOn(machine: String): Boolean = machines.isEmpty() || machine in machines

    fun insertInto(controller: EmulatorController) {
        runCatching { controller.readAsset("floppies/$file") }
            .onSuccess { controller.insertFloppy(0, it, file, "builtin", false) }
            .onFailure { controller.reportError("载入内置软盘失败：${it.message}") }
    }

    companion object {
        fun load(controller: EmulatorController): List<BuiltinFloppy> = runCatching {
            val array = org.json.JSONArray(controller.readAsset("floppies/builtin.json").toString(Charsets.UTF_8))
            val rank = mapOf("系统" to 0, "学习" to 1, "游戏" to 2)
            (0 until array.length()).map { index ->
                val item = array.getJSONObject(index)
                val machines = item.optJSONArray("machines")?.let { ids ->
                    (0 until ids.length()).map { ids.getString(it) }
                } ?: emptyList()
                BuiltinFloppy(
                    file = item.getString("file"),
                    label = item.getString("label"),
                    category = item.optString("category", ""),
                    machines = machines,
                )
            }.sortedWith(compareBy({ rank[it.category] ?: 3 }, { it.category }, { it.label }))
        }.getOrDefault(emptyList())
    }
}

/** 内置软盘条目，按当前机型过滤。 */

/* ===================================================================
 * 外设拟物面板 —— 按 Web 版一比一移植
 *
 * 参考源（Web 版）：
 *   · FloppyDrive.tsx + app.css 的 .fd* 规则
 *   · PeripheralPanel.tsx + PeripheralHardware.css 的 .printer-* / .tape-* / .hardware-key
 *
 * 安卓无法直接写 CSS，这里用 BoxWithConstraints 按 Web 版的百分比定位
 * 逐块还原几何，用 Brush.verticalGradient + drawBehind 还原 box-shadow / inset。
 * 尺寸单位：比例（0~1）基于可用区域 w/h（dp）。
 * =================================================================== */

/* ------------------------------ 通用小件 ------------------------------ */

/**
 * 内嵌阴影（Web: box-shadow: inset ...）。
 * Compose 的 border/drawBehind 没有 inset，这里在边缘画渐隐条带近似。
 */
private fun Modifier.insetShadow(
    top: Float = 0f,
    bottom: Float = 0f,
    left: Float = 0f,
    right: Float = 0f,
    topColor: Color = Color.Black,
    bottomColor: Color = Color.Black,
    leftColor: Color = Color.Black,
    rightColor: Color = Color.Black,
): Modifier = this.drawBehind {
    if (top > 0f) {
        drawRect(
            brush = Brush.verticalGradient(listOf(topColor, topColor.copy(alpha = 0f)), startY = 0f, endY = top),
            size = Size(size.width, top),
        )
    }
    if (bottom > 0f) {
        drawRect(
            brush = Brush.verticalGradient(
                listOf(bottomColor.copy(alpha = 0f), bottomColor),
                startY = size.height - bottom,
                endY = size.height,
            ),
            topLeft = Offset(0f, size.height - bottom),
            size = Size(size.width, bottom),
        )
    }
    if (left > 0f) {
        drawRect(
            brush = Brush.horizontalGradient(listOf(leftColor, leftColor.copy(alpha = 0f)), startX = 0f, endX = left),
            size = Size(left, size.height),
        )
    }
    if (right > 0f) {
        drawRect(
            brush = Brush.horizontalGradient(
                listOf(rightColor.copy(alpha = 0f), rightColor),
                startX = size.width - right,
                endX = size.width,
            ),
            topLeft = Offset(size.width - right, 0f),
            size = Size(right, size.height),
        )
    }
}

/**
 * 按 CSS `box-shadow` 语义绘制（`ox oy blur spread color`，可 inset）。
 * 参数单位是 dp（= CSS px），内部转 px。
 * 不用 Compose `Modifier.shadow()`：它只有 elevation、参数对不上 CSS，且会被父级 clip 裁掉。
 *
 * blur 的近似：n 层递减带叠加，每层 alpha = color.alpha / n、扩张量 0→blur 递增
 * → 中心（边缘最深处）累加后 ≈ color.alpha，向外渐隐。
 */
private fun DrawScope.cssShadow(
    radius: Float,
    ox: Float = 0f,
    oy: Float = 0f,
    blur: Double = 0.0,         // dp
    spread: Float = 0f,
    color: Color = Color.Black,
    inset: Boolean = false,
) {
    val blurPx = blur.dp.toPx()
    val n = 10
    val aPer = color.alpha / n
    /* 层的外扩量取 [-blur/2, +blur/2]（CSS 高斯模糊在矩形边界处 alpha≈50%，
     * 边界外 blur 距离降到 0、边界内 blur 距离升到 100%）。
     * 若从 0 取到 +blur，边界处就已是 100% → 实心区大一圈，整体偏黑。 */
    val half = blurPx / 2f
    if (inset) {
        for (i in 1..n) {
            val grow = -half + blurPx * (i / n.toFloat())
            val topH = (grow + oy).coerceAtLeast(0f)
            if (topH > 0f) {
                drawRect(
                    color = color.copy(alpha = aPer),
                    topLeft = Offset(radius, 0f),
                    size = Size(size.width - radius * 2, topH),
                )
            }
            val botH = (grow - oy).coerceAtLeast(0f)
            if (botH > 0f) {
                drawRect(
                    color = color.copy(alpha = aPer),
                    topLeft = Offset(radius, size.height - botH),
                    size = Size(size.width - radius * 2, botH),
                )
            }
            val leftW = (grow + ox).coerceAtLeast(0f)
            if (leftW > 0f) {
                drawRect(
                    color = color.copy(alpha = aPer),
                    topLeft = Offset(0f, radius),
                    size = Size(leftW, size.height - radius * 2),
                )
            }
            val rightW = (grow - ox).coerceAtLeast(0f)
            if (rightW > 0f) {
                drawRect(
                    color = color.copy(alpha = aPer),
                    topLeft = Offset(size.width - rightW, radius),
                    size = Size(rightW, size.height - radius * 2),
                )
            }
        }
    } else {
        for (i in 1..n) {
            val grow = spread - half + blurPx * (i / n.toFloat())
            if (size.width + grow * 2 <= 0f || size.height + grow * 2 <= 0f) continue
            drawRoundRect(
                color = color.copy(alpha = aPer),
                topLeft = Offset(ox - grow, oy - grow),
                size = Size(size.width + grow * 2, size.height + grow * 2),
                cornerRadius = CornerRadius(radius + grow),
            )
        }
    }
}

/**
 * 硬件拟物键（Web: .hardware-key）。
 *
 *   底：linear-gradient(#ede4cd, #d1c4a7)
 *   边：1px #716853，底边 3px 加厚
 *   高光：inset 0 1px #fff8e8
 *   字：600 11px #2e281d
 *   accent：linear-gradient(#b7c4a1, #8f9e7c) 字 #173022 边 #716853
 *   record：linear-gradient(#b84d3d, #8b3028) 字 #fff0e1 边 #6d332b 高光 #f69c85
 *   按下：translateY(1px)
 *   禁用：opacity .72 + 字 #585243
 */
@Composable
fun HardwareKey(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    accent: Boolean = false,
    record: Boolean = false,
    icon: String? = null,
    iconSmall: Boolean = false,
    iconLetterSpacing: TextUnit? = null,
    minHeight: Dp = 26.dp,
    horizontalPadding: Dp = 7.dp,
    bottomBorder: Dp = 1.dp,
    modifier: Modifier = Modifier,
) {
    /* CSS .hardware-key:active:not(:disabled) { transform: translateY(1px) }
       手动 pressed 标志在同一帧置真又置假，看不到按下态；改用 interactionSource 实时取。 */
    val context = androidx.compose.ui.platform.LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val bg = when {
        record -> listOf(Color(0xFFB84D3D), Color(0xFF8B3028))
        accent -> listOf(Color(0xFFB7C4A1), Color(0xFF8F9E7C))
        else -> listOf(Color(0xFFEDE4CD), Color(0xFFD1C4A7))
    }
    val borderColor = when {
        record -> Color(0xFF6D332B)
        else -> Color(0xFF716853)
    }
    val textColor = when {
        !enabled -> Color(0xFF585243)
        record -> Color(0xFFFFF0E1)
        accent -> Color(0xFF173022)
        else -> Color(0xFF2E281D)
    }
    val topLine = when {
        record -> Color(0xFFF69C85)
        else -> Color(0xFFFFF8E8)
    }
    Box(
        modifier = modifier
            .padding(end = 5.dp)
            .offset(y = if (pressed) 1.dp else 0.dp)
            .alpha(if (enabled) 1f else 0.72f)
            .background(vg(bg), RoundedCornerShape(3.dp))
            .border(1.dp, borderColor, RoundedCornerShape(3.dp))
            .drawBehind {
                /* CSS: border 1px，border-bottom-width 3px —— 底部再加厚 2dp（默认 1dp 不变其他面板）。 */
                val extra = (bottomBorder - 1.dp).toPx()
                if (extra > 0f) {
                    drawRect(
                        color = borderColor,
                        topLeft = Offset(0f, size.height - bottomBorder.toPx()),
                        size = Size(size.width, extra),
                    )
                }
                drawLine(
                    topLine,
                    Offset(0f, 0.5f),
                    Offset(size.width, 0.5f),
                    strokeWidth = 1f,
                )
            }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = {
                    /* 按钮音效：硬件键按下响 key()。 */
                    UiSfx.click(context)
                    onClick()
                },
            )
            .heightIn(min = minHeight)
            .padding(horizontal = horizontalPadding, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Text(
                    icon,
                    color = textColor,
                    fontSize = if (iconSmall) 8.sp else 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 11.sp,
                    letterSpacing = iconLetterSpacing ?: 0.sp,
                    maxLines = 1,
                    modifier = Modifier.padding(end = 3.dp),
                )
            }
            Text(
                text,
                color = textColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 13.sp,
                maxLines = 1,
            )
        }
    }
}

/* ===================================================================
 * 软驱拟物面板（Web: FloppyDrive.tsx + app.css .fd*）
 * =================================================================== */

/** 内置软盘下拉（DropdownMenuExpander，观感对齐 .periph-select）。 */
@Composable
private fun DropdownMenuExpander(
    items: List<BuiltinFloppy>,
    selectedFile: String,
    placeholder: String,
    onPick: (BuiltinFloppy) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    val selected = items.firstOrNull { it.file == selectedFile }
    val displayText = selected?.label ?: placeholder
    val categoryOrder = listOf("系统", "学习", "游戏")
    val categories = items.map { it.category }.distinct().sortedWith(
        Comparator { left, right ->
            val leftRank = categoryOrder.indexOf(left).let { if (it < 0) categoryOrder.size else it }
            val rightRank = categoryOrder.indexOf(right).let { if (it < 0) categoryOrder.size else it }
            if (leftRank != rightRank) leftRank - rightRank else left.compareTo(right)
        },
    )

    var anchorLeftPx by remember { mutableIntStateOf(0) }
    var anchorTopPx by remember { mutableIntStateOf(0) }
    var anchorBottomPx by remember { mutableIntStateOf(0) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
                .onGloballyPositioned { coords ->
                    val position = coords.positionInWindow()
                    anchorLeftPx = position.x.toInt().coerceAtLeast(0)
                    anchorTopPx = position.y.toInt()
                    anchorBottomPx = anchorTopPx + coords.size.height
                    anchorWidthPx = coords.size.width
                }
                .background(
                    vg(listOf(Color(0xFF39424B), Color(0xFF2A323A))),
                    RoundedCornerShape(3.dp),
                )
                .border(1.dp, Color(0xFF504638), RoundedCornerShape(3.dp))
                .clickable { UiSfx.get(context).pick(); expanded = true }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = displayText,
                color = if (selected == null) Color(0xFF8A94A0) else Color(0xFFFFF2D9),
                fontSize = 12.sp,
                fontWeight = if (selected == null) FontWeight.Normal else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("▾", color = Color(0xFFA9B3BC), fontSize = 10.sp)
        }
        SlideMenuPopup(
            expanded = expanded,
            onDismiss = { expanded = false },
            anchorLeftPx = anchorLeftPx,
            anchorTopPx = anchorTopPx,
            anchorBottomPx = anchorBottomPx,
            anchorWidthPx = anchorWidthPx,
            maxMenuHeightDp = 320.dp,
        ) {
            for (category in categories) {
                Text(
                    category,
                    color = LedAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                for (item in items.filter { it.category == category }) {
                    Text(
                        item.label,
                        color = if (item.file == selectedFile) LedAmber else Color(0xFFECF1F6),
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                expanded = false
                                onPick(item)
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/* ------------------------------------------------------------------ 软驱 */

@Composable
fun FloppyPanel(controller: EmulatorController, catalog: List<BuiltinFloppy>) {
    var slots by remember { mutableStateOf<List<EmulatorController.FloppySlot>>(emptyList()) }
    var machine by remember(controller) { mutableStateOf(controller.currentMachineId) }
    val builtin = remember(catalog, machine) { catalog.filter { it.runsOn(machine) } }
    val context = LocalContext.current

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "导入盘.img"
            val image = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            controller.insertFloppy(0, image, name, "file", false)
        }
    }

    var exportSlot by remember { mutableStateOf(0) }
    val exportScope = LocalLifecycleOwner.current.lifecycleScope
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val slot = exportSlot
        exportScope.launch {
            try {
                val disk = controller.diskExport(slot) ?: error("软盘已移除")
                withContext(Dispatchers.IO) {
                    val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开保存位置")
                    output.use { it.write(disk.bytes) }
                }
                controller.markDiskExported(slot, disk)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                controller.reportError("保存软盘失败")
            }
        }
    }

    LaunchedEffect(controller) {
        while (true) {
            machine = controller.currentMachineId
            val next = controller.floppySlots()
            if (next != slots) slots = next
            delay(120L)
        }
    }

    Column(Modifier.fillMaxWidth()) {
        /* periph-head：标题 + 单驱动器时显示盘名（Web: .periph-head）。 */
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "软驱（${slots.size} 个）",
                color = Color(0xFFE9EFF5),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            val single = slots.size == 1 && slots[0].inserted
            if (single) {
                Text(
                    slots[0].name + if (slots[0].modified) " *" else "",
                    color = Color(0xFF9FB2BD),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 8.dp).weight(1f),
                )
            }
        }

        slots.forEach { slot ->
            FloppyDriveFace(
                slot = slot,
                onEject = { controller.ejectFloppy(slot.index) },
                onInsertClick = { importLauncher.launch(arrayOf("*/*")) },
                onBlank = { controller.insertBlankFloppy(slot.index) },
                onWriteProtect = { controller.setFloppyWriteProtected(slot.index, it) },
                onExport = { exportSlot = slot.index; exportLauncher.launch("floppy.img") },
            )
        }

        if (builtin.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("内置软盘", color = Color(0xFFE9EFF5), fontSize = 11.sp)
                Box(modifier = Modifier.weight(1f).padding(start = 6.dp)) {
                    var builtinPick by remember { mutableStateOf("") }
                    DropdownMenuExpander(
                        items = builtin,
                        selectedFile = builtinPick,
                        placeholder = if (slots.getOrNull(0)?.inserted == true) "已插入镜像" else "选择镜像",
                        onPick = { item ->
                            builtinPick = item.file
                            item.insertInto(controller)
                        },
                    )
                }
            }
        }
    }
}

/**
 * 一块软驱拟物面板（Web: .fd）。
 *
 * 几何（以面板 4.4:1 的 w×h 为基准，全部来自 app.css）：
 *   机身 .fd            aspect 4.4/1，圆角 6/4，渐变 #DBD0B2→#C4B99C 42%→#B1A78E，
 *                       边 #877F6A / 底 #6F6754，上沿内高光 #F3E7C5，外投影 3dp
 *   槽口 .fd-slot       left 7.7% width 85.9% top 21.5% height 18.5%
 *   盘腔 .fd-cavity     槽口内 left 3% width 94% top 8% bottom 12%  #040405
 *   盘壳 .fd-disc       left 7.7% width 85.9% top 23.3% height 17.0%
 *   中段 .fd-slot-mid   left 7.7%+85.9%/3  width 85.9%/3  top 5.9% height 88%
 *   写保护 .fd-wp       left 5% top 63% width 10% height 19%（滑块 46%×84%）
 *   LED  .fd-led        left 23.6% width 4.5% top 75.6% height 7.4%
 *   插入 .fd-insert     right 12.5% top 61.5% width 10.5% height 22%
 *   新盘 .fd-blank      right 1.5%  同上尺寸
 *   存   .fd-save       right 24%  同上尺寸（仅 inserted && modified）
 */
@Composable
private fun FloppyDriveFace(
    slot: EmulatorController.FloppySlot,
    onEject: () -> Unit,
    onInsertClick: () -> Unit,
    onBlank: () -> Unit,
    onWriteProtect: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val inserted = slot.inserted
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 6.dp),
    ) {
        val w = maxWidth.value
        val h = (w / 4.4f)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(h.dp)
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                .shadow(3.dp, RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp))
                .background(
                    Brush.verticalGradient(
                        0.00f to Color(0xFFDBD0B2),
                        0.42f to Color(0xFFC4B99C),
                        1.00f to Color(0xFFB1A78E),
                    ),
                    RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                )
                .border(
                    1.dp,
                    Brush.verticalGradient(listOf(Color(0xFF877F6A), Color(0xFF6F6754))),
                    RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp),
                )
                .drawBehind {
                    /* inset 0 1px #f3e7c5：机身顶面受光亮线。 */
                    drawLine(
                        Color(0xFFF3E7C5),
                        Offset(0f, 0.5f),
                        Offset(size.width, 0.5f),
                        strokeWidth = 1f,
                    )
                },
        ) {
            /* ::before 斜向反光（116deg 极淡白）。 */
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        drawRect(
                            brush = Brush.linearGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.07f),
                                    Color.White.copy(alpha = 0.02f),
                                    Color.Transparent,
                                ),
                                start = Offset(0f, 0f),
                                end = Offset(size.width * 0.7f, size.height * 1.4f),
                            ),
                        )
                    },
            )

            /* 槽口盒（zIndex 1）：深色凹槽。 */
            val slotW = 0.859f * w
            val slotH = 0.185f * h
            Box(
                modifier = Modifier
                    .offset(x = (0.077f * w).dp, y = (0.215f * h).dp)
                    .size(slotW.dp, slotH.dp)
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color(0xFF08090A),
                            0.42f to Color(0xFF101214),
                            1.00f to Color(0xFF17191C),
                        ),
                    )
                    /* Web .fd-slot 的 box-shadow：
                     *   inset 0 2px 5px rgba(0,0,0,.95) / inset 0 -1px 0 W.06 / 0 1px 0 W.18（外，槽口下方 1px）。 */
                    .drawBehind {
                        drawRect(
                            color = Color.White.copy(alpha = 0.18f),
                            topLeft = Offset(0f, size.height),
                            size = Size(size.width, 1.dp.toPx()),
                        )
                    }
                    .drawBehind {
                        cssShadow(0f, 0f, 2.dp.toPx(), 5.0, 0f, Color.Black.copy(alpha = 0.95f), inset = true)
                        drawLine(
                            Color.White.copy(alpha = 0.06f),
                            Offset(0f, size.height - 0.5f),
                            Offset(size.width, size.height - 0.5f),
                            strokeWidth = 1.dp.toPx(),
                        )
                    },
            ) {
                /* 防尘滑门（Web .fd-shutter）：未插盘时可见，插盘后收起。
                 * left 3% width 94% top 30% height 58%，圆角 0.5px。 */
                if (!inserted) {
                    Box(
                        modifier = Modifier
                            .offset(x = (slotW * 0.03f).dp, y = (slotH * 0.30f).dp)
                            .size((slotW * 0.94f).dp, (slotH * 0.58f).dp)
                            .drawBehind {
                                /* 0 -1px 2px rgba(0,0,0,.9) + 0 1px 2px rgba(0,0,0,.7) */
                                cssShadow(0.5.dp.toPx(), 0f, -1.dp.toPx(), 2.0, 0f, Color.Black.copy(alpha = 0.9f), inset = false)
                                cssShadow(0.5.dp.toPx(), 0f, 1.dp.toPx(), 2.0, 0f, Color.Black.copy(alpha = 0.7f), inset = false)
                            }
                            .background(
                                Brush.verticalGradient(
                                    0.00f to Color(0xFFE2E6EA),
                                    0.22f to Color(0xFFB6BCC1),
                                    0.62f to Color(0xFF8D9297),
                                    1.00f to Color(0xFF5F6468),
                                ),
                                RoundedCornerShape(0.5.dp),
                            )
                            .drawBehind {
                                /* inset 0 1px 0 rgba(255,255,255,.85) */
                                drawLine(
                                    Color.White.copy(alpha = 0.85f),
                                    Offset(0f, 0.5f), Offset(size.width, 0.5f),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            },
                    )
                }

                /* 盘腔（槽口内深色凹槽）。 */
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = (slotW * 0.03f).dp,
                            end = (slotW * 0.03f).dp,
                            top = (slotH * 0.08f).dp,
                            bottom = (slotH * 0.12f).dp,
                        )
                        .background(Color(0xFF040405))
                        /* Web .fd-cavity: inset 0 1px 2px rgba(0,0,0,.9)。 */
                        .drawBehind {
                            cssShadow(0f, 0f, 1.dp.toPx(), 2.0, 0f, Color.Black.copy(alpha = 0.9f), inset = true)
                        },
                )
            }

            /* 盘壳（zIndex 4）：插盘后横贯槽口的一条金属盘壳。 */
            if (inserted) {
                val discBg = when (slot.source) {
                    "builtin" -> listOf(0.00f to Color(0xFF9FC8EC), 0.18f to Color(0xFF699ACB), 0.53f to Color(0xFF436B9B), 1.00f to Color(0xFF25466B))
                    "file" -> listOf(0.00f to Color(0xFFECCA8C), 0.18f to Color(0xFFD5A458), 0.53f to Color(0xFFA87535), 1.00f to Color(0xFF69451F))
                    else -> listOf(
                        0.00f to Color(0xFFC3C9CE), 0.06f to Color(0xFFB8BEC3),
                        0.18f to Color(0xFFA8AEB4), 0.34f to Color(0xFF969CA2),
                        0.50f to Color(0xFF878D93), 0.66f to Color(0xFF787E84),
                        0.82f to Color(0xFF686E73), 1.00f to Color(0xFF585E63),
                    )
                }
                /* 盘壳（Web .fd-disc）：6 条 box-shadow 照 CSS 写
                 *   inset 0 1px 0 W.38 / inset 0 2px 3px W.12 / inset 0 -2px 4px K.55
                 *   inset 2px 0 3px K.25 / inset -2px 0 3px K.25 / 0 2px 5px K.75（外投影）
                 * 外加 ::before 左端 2px 截面渐变、::after 底部 38% 暗带。 */
                Box(
                    modifier = Modifier
                        .zIndex(4f)
                        .offset(x = (0.077f * w).dp, y = (0.233f * h).dp)
                        .size((0.859f * w).dp, (0.170f * h).dp)
                        .drawBehind {
                            val rr = 0.5.dp.toPx()
                            /* ① 外投影（画在盘壳矩形之外） */
                            cssShadow(
                                radius = rr,
                                ox = 0f, oy = 2.dp.toPx(),
                                blur = 5.0, spread = 0f,
                                color = Color.Black.copy(alpha = 0.75f),
                                inset = false,
                            )
                        }
                        .background(Brush.verticalGradient(*discBg.toTypedArray()), RoundedCornerShape(0.5.dp))
                        .drawBehind {
                            val rr = 0.5.dp.toPx()
                            /* ② 内阴影 5 条 */
                            cssShadow(rr, 0f, 2.dp.toPx(), 3.0, 0f, Color.White.copy(alpha = 0.38f), inset = true)
                            cssShadow(rr, 0f, 2.dp.toPx(), 3.0, 0f, Color.White.copy(alpha = 0.12f), inset = true)
                            cssShadow(rr, 0f, -2.dp.toPx(), 4.0, 0f, Color.Black.copy(alpha = 0.55f), inset = true)
                            cssShadow(rr, 2.dp.toPx(), 0f, 3.0, 0f, Color.Black.copy(alpha = 0.25f), inset = true)
                            cssShadow(rr, -2.dp.toPx(), 0f, 3.0, 0f, Color.Black.copy(alpha = 0.25f), inset = true)
                            /* inset 0 1px 0 W.38 顶部 1px 实白线 */
                            drawLine(
                                Color.White.copy(alpha = 0.38f),
                                Offset(0f, 0.5f), Offset(size.width, 0.5f),
                                strokeWidth = 1.dp.toPx(),
                            )
                            /* ::before 左端 2px 截面渐变 */
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    listOf(Color.White.copy(alpha = 0.35f), Color.Black.copy(alpha = 0.30f)),
                                ),
                                size = Size(2.dp.toPx(), size.height),
                            )
                            /* ::after 底部 38% 暗带 */
                            drawRect(
                                brush = Brush.verticalGradient(
                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.28f)),
                                    startY = size.height * 0.62f,
                                    endY = size.height,
                                ),
                                topLeft = Offset(0f, size.height * 0.62f),
                                size = Size(size.width, size.height * 0.38f),
                            )
                        },
                )
            }

            /* 中段弧面（zIndex 3）：上段 9 档 + 下段 6 档。 */
            run {
                val midLeft = (0.077f + 0.859f * 0.3333f) * w
                val midW = 0.859f * 0.3334f * w
                val midTop = 0.059f * h
                val midH = 0.88f * h
                Box(
                    modifier = Modifier
                        .zIndex(3f)
                        .offset(x = midLeft.dp, y = midTop.dp)
                        .size(midW.dp, (midH * 0.178f).dp)
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color(0xFFE2D7BA),
                                0.08f to Color(0xFFDBD0B2),
                                0.16f to Color(0xFFD2C7A8),
                                0.26f to Color(0xFFC8BD9F),
                                0.40f to Color(0xFFBFB496),
                                0.56f to Color(0xFFB7AC8F),
                                0.74f to Color(0xFFAEA385),
                                0.90f to Color(0xFF9C9276),
                                1.00f to Color(0xFF3A3428),
                            ),
                        )
                        .drawBehind {
                            /* 横向圆柱侧壁压暗。 */
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    /* 中段斜面只保留极轻的左右转折，避免形成两条
                                       过重的纵向黑影。上下方向的弧面渐变仍保留。 */
                                    0.00f to Color.Black.copy(alpha = 0.08f),
                                    0.10f to Color.Black.copy(alpha = 0.03f),
                                    0.34f to Color.Transparent,
                                    0.66f to Color.Transparent,
                                    0.90f to Color.Black.copy(alpha = 0.03f),
                                    1.00f to Color.Black.copy(alpha = 0.08f),
                                ),
                            )
                        },
                )
                Box(
                    modifier = Modifier
                        .zIndex(3f)
                        .offset(x = midLeft.dp, y = (midTop + midH * 0.388f).dp)
                        .size(midW.dp, (midH * 0.612f).dp)
                        .background(
                            Brush.verticalGradient(
                                0.00f to Color(0xFF3A3428),
                                0.14f to Color(0xFF6D6553),
                                0.34f to Color(0xFF8D8471),
                                0.58f to Color(0xFFA89D84),
                                0.82f to Color(0xFFBCB197),
                                1.00f to Color(0xFFCDC2A4),
                            ),
                        )
                        .drawBehind {
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    /* 下段同样只留一点点纵向边缘阴影。 */
                                    0.00f to Color.Black.copy(alpha = 0.08f),
                                    0.14f to Color.Black.copy(alpha = 0.02f),
                                    0.50f to Color.Transparent,
                                    0.86f to Color.Black.copy(alpha = 0.02f),
                                    1.00f to Color.Black.copy(alpha = 0.08f),
                                ),
                            )
                        },
                )
            }

            /* 写保护滑块（Web .fd-wp）：left 5% top 63% width 10% height 19%。
             * 轨道 inset 0 1px 2px K.7；滑块外投影 0 1px 2px K.55 + 顶部内高光 inset 0 1px 0 W.45。 */
            Box(
                modifier = Modifier
                    .zIndex(5f)
                    .offset(x = (0.05f * w).dp, y = (0.63f * h).dp)
                    .size((0.10f * w).dp, (0.19f * h).dp)
                    .alpha(if (inserted) 1f else 0.4f)
                    /* ① 轨道内影 inset 0 1px 2px K.7 */
                    .background(
                        if (slot.writeProtected) Color(0xFF3A2E22) else Color(0xFF2C2F33),
                        RoundedCornerShape(3.dp),
                    )
                    .insetShadowTop(
                        alpha = 0.7f,
                        height = 2.dp,
                        shape = RoundedCornerShape(3.dp),
                    )
                    /* 边框：写保护 #1a1510 / 未保护 #141a17 */
                    .border(
                        1.dp,
                        if (slot.writeProtected) Color(0xFF1A1510) else Color(0xFF141A17),
                        RoundedCornerShape(3.dp),
                    )
                    .clickable(enabled = inserted) { UiSfx.get(context).toggle(!slot.writeProtected); onWriteProtect(!slot.writeProtected) },
            ) {
                /* 滑块本体：46% 宽、84% 高，写保护时靠右并变琥珀色。 */
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(1.dp),
                    contentAlignment = if (slot.writeProtected) Alignment.CenterEnd else Alignment.CenterStart,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.46f)
                            .fillMaxHeight(0.84f)
                            .shadow(
                                elevation = 1.5.dp,
                                shape = RoundedCornerShape(2.dp),
                                clip = false,
                                ambientColor = Color(0x8C000000),
                                spotColor = Color(0x8C000000),
                            )
                            .background(
                                vg(
                                    if (slot.writeProtected)
                                        listOf(Color(0xFFF0C078), Color(0xFFC08A3E))
                                    else
                                        listOf(Color(0xFF9AA3AC), Color(0xFF69727B))
                                ),
                                RoundedCornerShape(2.dp),
                            )
                            /* inset 0 1px 0 W.45 顶部亮线。线宽用 1.dp.toPx()（1f 只是 1 个物理像素，太小）。 */
                            .drawBehind {
                                val lw = 1.dp.toPx()
                                drawLine(
                                    Color.White.copy(alpha = 0.45f),
                                    Offset(lw, lw * 0.5f),
                                    Offset(size.width - lw, lw * 0.5f),
                                    strokeWidth = lw,
                                )
                            },
                    )
                }
            }

            /* LED 活动灯（Web .fd-led）：读盘（motor）时亮绿。
             * 灭：圆角 .5 边 #4c5443 底 #41483b→#333a2e，inset 0 1px 2px #121410 + 外 0 1px #e8dfc4；
             * 亮：底 #4dff8a，inset 0 1px 1px W.6 + 外光晕 0 0 4px/.9、0 0 8px/.5 + 外 0 1px 0 W.5。 */
            val ledShape = RoundedCornerShape(0.5.dp)
            val ledGlow = Color(0xFF4DFF8A)
            Box(
                modifier = Modifier
                    .zIndex(5f)
                    .offset(x = (0.236f * w).dp, y = (0.756f * h).dp)
                    .size((0.045f * w).dp, (0.074f * h).dp)
                    .drawBehind {
                        /* ① 外投影/光晕（画在盒子外） */
                        if (slot.motor) {
                            cssShadow(0.5.dp.toPx(), 0f, 0f, 4.0, 0f, ledGlow.copy(alpha = 0.9f), inset = false)
                            cssShadow(0.5.dp.toPx(), 0f, 0f, 8.0, 0f, ledGlow.copy(alpha = 0.5f), inset = false)
                            /* 0 1px 0 W.5 */
                            drawRect(
                                color = Color.White.copy(alpha = 0.5f),
                                topLeft = Offset(0f, size.height + 0f),
                                size = Size(size.width, 1.dp.toPx()),
                            )
                        } else {
                            /* 0 1px #e8dfc4 —— 框外下方 1px 亮线 */
                            drawRect(
                                color = Color(0xFFE8DFC4),
                                topLeft = Offset(0f, size.height),
                                size = Size(size.width, 1.dp.toPx()),
                            )
                        }
                    }
                    .background(
                        /* 灭 #41483b→#333a2e，亮 #4dff8a */
                        if (slot.motor) Brush.verticalGradient(listOf(ledGlow, ledGlow))
                        else Brush.verticalGradient(listOf(Color(0xFF41483B), Color(0xFF333A2E))),
                        ledShape,
                    )
                    .drawBehind {
                        /* ② 内阴影：灭 inset 0 1px 2px #121410 / 亮 inset 0 1px 1px W.6 */
                        if (slot.motor) {
                            cssShadow(0.5.dp.toPx(), 0f, 1.dp.toPx(), 1.0, 0f, Color.White.copy(alpha = 0.6f), inset = true)
                        } else {
                            cssShadow(0.5.dp.toPx(), 0f, 1.dp.toPx(), 2.0, 0f, Color(0xFF121410), inset = true)
                        }
                    }
                    .border(1.dp, Color(0xFF4C5443), ledShape),
            )

            /* 三颗米色键：插入/弹出、新盘、存。
               按 Web 版 .fd-insert(right 12.5%) / .fd-blank(right 1.5%) / .fd-save(right 24%)。 */
            val keyW = 0.105f * w
            val keyH = 0.22f * h
            val keyTop = 0.615f * h
            val keyShape = RoundedCornerShape(1.dp)
            val keyFont = 9.sp

            /* 按下态用 InteractionSource 实时取（手动置真置假在同一帧里 UI 看不到按下态）：
             * 按下 → 下移 0.5dp + inset 0 1px 2px K.3 内凹。 */
            @Composable
            fun keyModifier(
                rightPct: Float,
                interaction: MutableInteractionSource,
                clickable: Boolean,
                colors: List<Color>,
                onClick: () -> Unit,
            ): Modifier {
                val pressed by interaction.collectIsPressedAsState()
                return Modifier
                    .zIndex(5f)
                    .offset(x = (w - w * rightPct - keyW).dp, y = (keyTop + if (pressed) 0.5f else 0f).dp)
                    .size(keyW.dp, keyH.dp)
                    .shadow(1.dp, keyShape)
                    .background(Brush.verticalGradient(colors), keyShape)
                    .drawBehind {
                        /* inset 0 1px #f3e7c5：键帽顶面受光亮线（线宽 1dp，见写保护滑块注释）。 */
                        val lw = 1.dp.toPx()
                        drawLine(
                            Color(0xFFF3E7C5),
                            Offset(0f, lw * 0.5f),
                            Offset(size.width, lw * 0.5f),
                            strokeWidth = lw,
                        )
                    }
                    /* Web: border: 1px solid #6f6754; border-bottom-color: #5c5545 ——
                       下边框更深一档。在底边压 1px #5c5545。 */
                    .drawBehind {
                        val lw = 1.dp.toPx()
                        drawLine(
                            Color(0xFF5C5545),
                            Offset(0f, size.height - lw * 0.5f),
                            Offset(size.width, size.height - lw * 0.5f),
                            strokeWidth = lw,
                        )
                    }
                    /* :active → inset 0 1px 2px rgba(0,0,0,.3)（按下时键帽凹进去）。 */
                    .insetShadowTop(
                        alpha = if (pressed) 1f else 0f,
                        height = 2.dp,
                        shape = keyShape,
                        color = Color.Black.copy(alpha = 0.3f),
                    )
                    .border(1.dp, Color(0xFF6F6754), keyShape)
                    .clickable(
                        interactionSource = interaction,
                        indication = LocalIndication.current,
                        enabled = clickable,
                        onClick = {
                            /* 按钮音效。 */
                            UiSfx.click(context)
                            onClick()
                        },
                    )
            }

            val insertInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = keyModifier(
                    0.125f, insertInteraction, true,
                    /* .fd-insert：linear-gradient(180deg,#d3c8aa 0%,#c2b79a 52%,#b3a98e 100%) */
                    listOf(Color(0xFFD3C8AA), Color(0xFFC2B79A), Color(0xFFB3A98E)),
                ) {
                    if (inserted) onEject() else onInsertClick()
                },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (inserted) "弹出" else "插入",
                    color = Color(0xFF4A4030),
                    fontSize = keyFont,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(platformStyle = PlatformTextStyle(false)),
                )
            }

            val blankInteraction = remember { MutableInteractionSource() }
            Box(
                modifier = keyModifier(
                    0.015f, blankInteraction, !inserted,
                    /* .fd-blank：linear-gradient(180deg,#cbc0a2 0%,#bcb195 100%)（两段，比 insert 浅一档） */
                    listOf(Color(0xFFCBC0A2), Color(0xFFBCB195)),
                ) {
                    onBlank()
                }.alpha(if (!inserted) 1f else 0.45f),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "新盘",
                    /* .fd-blank: color #5b5142 */
                    color = Color(0xFF5B5142),
                    fontSize = keyFont,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    style = androidx.compose.ui.text.TextStyle(platformStyle = PlatformTextStyle(false)),
                )
            }

            if (inserted && slot.modified) {
                val saveInteraction = remember { MutableInteractionSource() }
                Box(
                    modifier = keyModifier(
                        0.24f, saveInteraction, true,
                        /* .fd-save：linear-gradient(180deg,#cfc4a6 0%,#b3a98e 100%) */
                        listOf(Color(0xFFCFC4A6), Color(0xFFB3A98E)),
                    ) {
                        onExport()
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "存",
                        /* .fd-save: color #5c4a2a */
                        color = Color(0xFF5C4A2A),
                        fontSize = keyFont,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        style = androidx.compose.ui.text.TextStyle(platformStyle = PlatformTextStyle(false)),
                    )
                }
            }
        }
    }
}

/* ===================================================================
 * 打印机拟物面板（Web: PeripheralPanel.tsx 打印机段 + PeripheralHardware.css）
 * =================================================================== */

@Composable
fun PrinterPanel(controller: EmulatorController) {
    var printer by remember { mutableStateOf<EmulatorController.PrinterState?>(null) }
    var showPrintView by remember { mutableStateOf(false) }
    var selectedPage by remember { mutableIntStateOf(-1) }
    var pageBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pageError by remember { mutableStateOf("") }
    var savingPrint by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    /* 有页面输出时 200ms（要跟打印进度），没有输出时放宽到 1 秒：
     * printerState() 要投递到模拟线程并阻塞等待返回（post/call 模式），
     * 面板可见期间固定 200ms 等于每秒 5 次跨线程往返 —— 打印机根本没输出时也在跑。
     * 与 Web 的轮询频率不冲突（Web 走自己的定时器），这里只是减少无谓唤醒。 */
    LaunchedEffect(controller) {
        while (true) {
            val state = controller.printerState()
            printer = state
            delay(if ((state?.pagesOutput ?: 0L) > 0L) 200L else 1000L)
        }
    }

    /* 预览页：显示当前选中页（默认最后一页）。 */
    LaunchedEffect(printer?.pagesOutput, printer?.pageRevision, selectedPage, showPrintView) {
        val state = printer
        if (!showPrintView || state == null || state.pagesOutput <= 0) return@LaunchedEffect
        val index = selectedPage.coerceIn(0, (state.pagesOutput - 1).toInt())
        val page = controller.printerPage(index)
        /* 每次替换前先回收旧的位图（先拷贝出引用、置空、再回收，避免同对象被二次回收）：
         * 翻页时旧位图若直接被新值覆盖、从不 recycle()，
         * Android 8 之前位图像素计入 Java 堆，反复翻页容易 GC 抖动。 */
        val old = pageBitmap
        pageBitmap = null
        if (page == null) {
            pageError = "无法读取打印页"
        } else {
            val bitmap = printPageBitmap(page)
            if (bitmap == null) {
                pageError = "页面解码失败"
            } else {
                pageBitmap = bitmap
                pageError = ""
            }
        }
        if (old != null && !old.isRecycled) old.recycle()
    }

    val savePdfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/pdf"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            savingPrint = true
            try {
                val pages = controller.printerPages()
                if (pages.isEmpty()) {
                    pageError = "没有可导出的打印页"
                } else {
                    withContext(Dispatchers.IO) {
                        val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开保存位置")
                        output.use { writePrintPdf(pages, it) }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pageError = "保存 PDF 失败"
            } finally {
                savingPrint = false
            }
        }
    }

    /* 保存本页 PNG（Web: savePrintPng → toBlob('image/png')）。
       Web 直接拿预览 canvas 的像素原尺寸存 PNG（1-bit 位图像素宽，不做 A4 缩放），
       这里复用 printPageBitmap 的原尺寸位图压缩成 PNG。 */
    val savePngLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("image/png"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            savingPrint = true
            try {
                val current = selectedPage.coerceIn(0, (printer?.pagesOutput ?: 0L).toInt() - 1)
                val page = controller.printerPage(current)
                val bitmap = page?.let { printPageBitmap(it) }
                if (bitmap == null) {
                    pageError = "无法读取打印页"
                } else {
                    try {
                        withContext(Dispatchers.IO) {
                            val output = context.contentResolver.openOutputStream(uri) ?: error("无法打开保存位置")
                            output.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        }
                        pageError = ""
                    } finally {
                        /* 保存用的临时位图用完就回收（预览用的是另一份）。 */
                        if (!bitmap.isRecycled) bitmap.recycle()
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                pageError = "保存 PNG 失败"
            } finally {
                savingPrint = false
            }
        }
    }

    val state = printer
    if (state == null) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
            PeripheralNote("当前机型没有打印机")
        }
        return
    }

    /* 进纸行进距离。
     *
     * 不能直接用 state.headOffset：核心的 ember_printer_head_offset 已经是
     * 「恒返回 0」的兼容桩（见 ember_web_api.cpp），所以 headTravel 永远为 0，
     * 孔带/虚线/墨迹完全不动（打印机进纸器不动）。
     *
     * Web 版同样拿不到真值（paperHeadOffset 恒 0）；安卓这边要有走纸观感：
     * 页面有内容时用时间推进，
     * 保持 Web 的比例（0.07 屏幕像素/核心像素）与回绕周期（35*2 = 70px）。
     * 没有内容时保持 0，静止不动。
     *
     * 走纸判据 = 有墨 && 还没停在撕纸位（hasContent && !saved）。
     * 只用 hasContent 不够：核心 pageHasContent() = pageOpen_ && hasInk_，
     * 打印结束「空闲超时」走的 showAtTearOff() 只设 previewed_=true、dirty_=false，
     * 不清 hasInk_ 也不关页 → hasContent 一直 true → 走纸停不下来。
     * 发 FF（0x0C）换页的 ROM（裕兴 WPS97II、步步高 WPS）会 closePage 把 hasInk_ 清掉，
     * 所以那些能正常启停；不发 FF 的（裕兴老版 WPS、小霸王 WPS）只靠超时停在撕纸位，
     * hasContent 恒 true → 走纸一直转（实测的差异）。
     * pageSaved() = hasContent && previewed_ && !dirty_ 就是「已停在撕纸位、其后没有新内容」：
     * 超时一停 saved=true → 停；再收到数据打点 dot() 把 dirty_ 置回 true → saved 回落 → 恢复。
     * 与 Web 端 useEmulator.ts 的判据一致。 */
    var headTravel by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.hasContent, state.saved, state.model) {
        if (!state.hasContent || state.saved || state.model == 0) {
            headTravel = 0f
            return@LaunchedEffect
        }
        while (true) {
            // 约 14 屏幕像素/秒，与 Web 在打印时的观感相近（Web 里真有机芯推进时）。
            headTravel = (headTravel + 0.28f) % 70f
            delay(20L)
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        /* periph-head：标题 + 已输出页数。 */
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("打印机", color = Color(0xFFE9EFF5), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "已输出 ${state.pagesOutput} 页",
                color = Color(0xFF9FB2BD),
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        /* .printer-machine：米色机身。
         * Web box-shadow: inset 0 1px #f1e6ce, 0 2px 4px #0008 ——
         *   ① 顶部内高光 #f1e6ce（drawBehind 画 1px 亮线）
         *   ② 外投影用 Modifier.shadow(2.dp)（对齐 Web 立体感） */
        val machineShape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(2.dp, machineShape)
                .clip(machineShape)
                .background(
                    vg(listOf(Color(0xFFD7CDB6), Color(0xFFB4A98F))),
                    machineShape,
                )
                .drawBehind {
                    drawLine(
                        Color(0xFFF1E6CE),
                        Offset(1.dp.toPx(), 0.5f),
                        Offset(size.width - 1.dp.toPx(), 0.5f),
                        strokeWidth = 1f,
                    )
                }
                .border(1.dp, Color(0xFF817864), machineShape)
                .padding(6.dp),
        ) {
            /* .printer-feed：送纸口（42px 高，底部 3px 内边距）。 */
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .padding(bottom = 3.dp)
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                    .background(
                        Brush.verticalGradient(
                            0.00f to Color(0xFFADA28B),
                            0.63f to Color(0xFFC5BBA3),
                            0.64f to Color(0xFFA99E86),
                            1.00f to Color(0xFF8A7F6B),
                        ),
                        RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp),
                    )
                    .insetShadow(top = 5f, topColor = Color(0x99695F4D)),
                contentAlignment = Alignment.BottomCenter,
            ) {
                if (state.model != 0) {
                    /* .printer-sheet：纸面（35px 高；CSS box 的 width/height 是内容盒，
                       border 会再撑大 2px，所以这里按 35 + 2 = 37dp 并自己画 1px 边，
                       画出来的纸面高度才和 Web 一致）。
                       ⚠️ 「输出纸张改跟进纸器一样宽」指的是
                       **打印页预览**（下面那个 A4 Box），不是这张进纸器打孔纸 ——
                       这里必须保持 0.70f（改成 1f 是错的）。 */
                    androidx.compose.foundation.Canvas(
                        modifier = Modifier
                            .fillMaxWidth(0.70f)
                            .height(37.dp),
                    ) {
                        val w = size.width
                        val h = size.height
                        /* Canvas 坐标是**物理 px**，而这块 Canvas 里的数值全是从 Web 的
                           CSS px 直接抄来的裸数字 —— 不做 dp→px 换算的话，2x/3x 屏上
                           整张孔带会被缩小 density 倍（6px 的 tile、1.6px 的孔画出来
                           只有一半不到），看着就是「孔太小」。
                           下面统一用 p = 1 CSS px 对应的物理像素数来换算。 */
                        val p = 1.dp.toPx()
                        /* 纸面底色：linear-gradient(#fffbed, #eee5cd)。 */
                        drawRect(
                            brush = Brush.verticalGradient(
                                listOf(Color(0xFFFFFBED), Color(0xFFEEE5CD)),
                                startY = 0f,
                                endY = h,
                            ),
                            topLeft = Offset(0f, 0f),
                            size = Size(w, h),
                        )
                        /* 边框 1px #e3d8b8，底边 0（Web: border-bottom: 0）。 */
                        drawRect(
                            color = Color(0xFFE3D8B8),
                            topLeft = Offset(0f, 0f),
                            size = Size(w, h),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = p),
                        )
                        /* 投影 1px 0 3px #554d3f80：左侧 3px 竖条渐隐。 */
                        drawRect(
                            brush = Brush.horizontalGradient(
                                listOf(Color(0x80554D3F), Color(0x80554D3F).copy(alpha = 0f)),
                                startX = -3f * p,
                                endX = 0f,
                            ),
                            topLeft = Offset(-3f * p, 0f),
                            size = Size(3f * p, h),
                        )
                        /* 两侧孔带：radial-gradient 圆点、5px×6px repeat-y，整体随 -paperTravel 滚动。
                           孔位：x = 2px + 2.5px 中心，右列 100% - 3px 处。
                           Web: radial-gradient(circle at center, #a19881 1.1px, transparent 1.6px)
                           —— 实心半径 1.1px、1.1→1.6px 渐隐，用两圈同心圆近似这个渐变。
                           （尺寸都要乘 p，见上面 p 的说明。） */
                        val stepY = 6f * p
                        val travel = headTravel * p
                        val holeColor = Color(0xFFA19881)
                        /* **孔带和墨迹都往下走**（y 递增方向），
                           与 Web 的 background-position-y: +travel 一致。
                           起点 y 必须对 travel 取模（travel % stepY），
                           始终落在 [-stepY, 0) 这一格内：
                           若写成 `var y = travel - stepY`，travel 一路增大、起点跟着往下走，
                           孔带整体下移之后**纸面顶部就空出来没孔了**。
                           取模后整张纸从上到下始终有孔、且无缝滚动。 */
                        var y = (travel % stepY) - stepY
                        while (y < h + stepY) {
                            val cy = y + stepY / 2f
                            for (cx in arrayOf(4.5f * p, w - 4.5f * p)) {
                                // 渐变的羽化段（1.1 → 1.6）：用半透明外圈近似
                                drawCircle(
                                    holeColor.copy(alpha = 0.45f),
                                    radius = 1.35f * p,
                                    center = Offset(cx, cy),
                                )
                                drawCircle(holeColor, radius = 1.1f * p, center = Offset(cx, cy))
                            }
                            y += stepY
                        }
                        /* 虚线：1px dotted #c9bca0，left/right: 8px。用逐段小线段画。 */
                        val dotColor = Color(0xFFC9BCA0)
                        var dy = 0f
                        while (dy < h) {
                            drawLine(
                                dotColor,
                                Offset(8f * p, dy),
                                Offset(8f * p, (dy + 2f * p).coerceAtMost(h)),
                                strokeWidth = p,
                            )
                            drawLine(
                                dotColor,
                                Offset(w - 8f * p, dy),
                                Offset(w - 8f * p, (dy + 2f * p).coerceAtMost(h)),
                                strokeWidth = p,
                            )
                            dy += 3f * p
                        }
                        /* .printer-ink：left/right 12%，height 17px，top = paperTravel；
                           repeating-linear-gradient(180deg,#000 0 1px,transparent 1px 4px)。 */
                        if (state.hasContent) {
                            val inkLeft = w * 0.12f
                            val inkWidth = w - inkLeft * 2f
                            /* 墨迹也往下走（与孔带同向，都往下）。 */
                            val inkTop = travel
                            val inkBottom = (inkTop + 17f * p).coerceAtMost(h)
                            var iy = inkTop
                            while (iy < inkBottom) {
                                drawLine(
                                    Color.Black,
                                    Offset(inkLeft, iy),
                                    Offset(inkLeft + inkWidth, iy),
                                    strokeWidth = p,
                                )
                                iy += 4f * p
                            }
                        }
                    }
                }
                /* .printer-slot：底部黑缝。
                 * Web: box-shadow: 0 1px #d6c9ad, inset 0 1px 2px #000 ——
                 *   ① 缝下沿 1px 米白高光 #d6c9ad（画在黑缝下方，用 drawBehind 偏移 1px）
                 *   ② 缝上沿内阴影 inset 0 1px 2px #000（凹槽感） */
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .height(5.dp)
                        .drawBehind {
                            drawRoundRect(
                                color = Color(0xFFD6C9AD),
                                topLeft = Offset(0f, 1.dp.toPx()),
                                size = size,
                                cornerRadius = CornerRadius(3.dp.toPx()),
                            )
                        }
                        .background(Color(0xFF252520), RoundedCornerShape(3.dp))
                        .insetShadowTop(
                            alpha = 1f,
                            height = 2.dp,
                            shape = RoundedCornerShape(3.dp),
                            color = Color.Black,
                        ),
                )
            }

            /* .printer-deck：深色仪表板。 */
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .background(Color(0xFFA69B82), RoundedCornerShape(3.dp))
                    .padding(5.dp),
            ) {
                /* .printer-settings：两列下拉（型号 / 纸张）。 */
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("型号", color = Color(0xFF29271F), fontSize = 10.sp)
                        PrinterSelect(
                            options = listOf("不接", "9 针", "24 针"),
                            selected = state.model,
                            onSelect = { controller.setPrinterModel(it) },
                        )
                    }
                    Column(Modifier.weight(1.2f)) {
                        Text("纸张", color = Color(0xFF29271F), fontSize = 10.sp)
                        PrinterSelect(
                            options = listOf("窄行 80 列", "宽行 136 列"),
                            selected = if (state.model == 2) state.paper else 0,
                            enabled = state.model == 2,
                            onSelect = { controller.setPrinterPaper(it) },
                        )
                    }
                }
                /* .hardware-keys：查看打印记录 + 退纸。 */
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HardwareKey(
                        text = if (showPrintView) "隐藏打印预览" else "查看打印记录",
                        onClick = { showPrintView = !showPrintView },
                        enabled = state.pagesOutput > 0,
                        modifier = Modifier.weight(1f),
                    )
                    HardwareKey(
                        text = "退纸",
                        onClick = { controller.flushPrinterPage() },
                        enabled = state.hasContent,
                        accent = true,
                    )
                }
            }

            if (state.saved) {
                Text(
                    "纸已停在撕纸位置，继续打印会接在同一张纸上",
                    color = Color(0xFF3B3327),
                    fontSize = 10.sp,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }

        /* 预览展开区：翻页 + 白纸预览 + 保存 PNG/PDF。 */
        if (showPrintView && state.pagesOutput > 0) {
            val total = state.pagesOutput.toInt()
            val current = if (selectedPage < 0) total - 1 else selectedPage.coerceIn(0, total - 1)
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HardwareKey(
                    text = "上一页",
                    onClick = { selectedPage = (current - 1).coerceAtLeast(0) },
                    enabled = current > 0,
                )
                Text(
                    "第 ${current + 1} / $total 页",
                    color = Color(0xFF9FB2BD),
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f),
                )
                HardwareKey(
                    text = "下一页",
                    onClick = { selectedPage = (current + 1).coerceAtMost(total - 1) },
                    enabled = current + 1 < total,
                )
            }
            val bitmap = pageBitmap
            if (bitmap != null) {
                /* 打印页预览按 A4 竖版纸张显示。A4 的物理比例是 210:297，
                   不能用打印点阵位图的宽高比，也不能 fillMaxWidth 后再压扁。
                   这里给白纸一个固定 A4 比例，限制最大宽度，位图只在纸内 Fit。 */
                /* 打印预览的宽度必须与打孔纸一致：
                   打孔纸 Canvas 的写法是 .fillMaxWidth(0.70f)，它的父容器是 .printer-feed，
                   而 .printer-feed 在 .printer-machine 里（左右各 6dp padding）。
                   => 打孔纸宽度 = (本 Column 宽度 − 12dp) × 0.70。
                   所以预览 Box 也走「左右各 6dp padding + fillMaxWidth(0.70f)」，
                   两者宽度才真正相同。 */
                Box(
                    modifier = Modifier
                        .padding(horizontal = 6.dp)
                        .fillMaxWidth(0.70f)
                        .aspectRatio(210f / 297f)
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 6.dp)
                        .background(Color.White, RoundedCornerShape(4.dp))
                        .border(1.dp, PanelBorder, RoundedCornerShape(4.dp))
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bitmap.asImageBitmap(),
                        contentDescription = "A4 打印纸预览",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            /* Web .printer-save-actions：flex + justify-content:center + gap 6px。
               不写 horizontalArrangement 的话两个键会贴在左边，
               这里补居中与 6dp 间距。 */
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            ) {
                HardwareKey(
                    text = "保存本页 PNG",
                    onClick = { savePngLauncher.launch("ember-print-${tapeFileStamp()}.png") },
                    enabled = !savingPrint,
                )
                HardwareKey(
                    text = "保存全部为 PDF",
                    onClick = { savePdfLauncher.launch("ember-print-${tapeFileStamp()}.pdf") },
                    enabled = !savingPrint,
                )
            }
        }
        if (pageError.isNotEmpty()) {
            PeripheralNote(pageError, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** 下拉选择（Web: .periph-select 的暗色控件观感）。 */
@Composable
private fun PrinterSelect(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    enabled: Boolean = true,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    var anchorLeftPx by remember { mutableIntStateOf(0) }
    var anchorTopPx by remember { mutableIntStateOf(0) }
    var anchorBottomPx by remember { mutableIntStateOf(0) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }
    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .alpha(if (enabled) 1f else 0.55f)
                .onGloballyPositioned { coords ->
                    val position = coords.positionInWindow()
                    anchorLeftPx = position.x.toInt().coerceAtLeast(0)
                    anchorTopPx = position.y.toInt()
                    anchorBottomPx = anchorTopPx + coords.size.height
                    anchorWidthPx = coords.size.width
                }
                .background(Color(0xFF302F28), RoundedCornerShape(3.dp))
                .border(1.dp, Color(0xFF504638), RoundedCornerShape(3.dp))
                .clickable(enabled = enabled) { UiSfx.get(context).pick(); expanded = true }
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                options.getOrNull(selected) ?: "",
                color = Color(0xFFFFF2D9),
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("▾", color = Color(0xFFA9B3BC), fontSize = 9.sp)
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
            options.forEachIndexed { index, label ->
                Text(
                    label,
                    color = if (index == selected) LedAmber else Color(0xFFECF1F6),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            expanded = false
                            onSelect(index)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/* ===================================================================
 * 磁带机拟物面板（Web: .tape-machine / .tape-door / .tape-reel /
 * .tape-window / .tape-ribbon / .tape-controls / .tape-export）
 *
 * 磁带机面板一比一复刻 Web 面板和功能，逐条对照 Web：
 *   - TSX: src/components/PeripheralPanel.tsx 的 tape 段（reelSizes、
 *     tapeMachineRef 转角 rAF、tape.input accept、四键/停止并导出、
 *     提示行与重新导出按钮）
 *   - CSS: src/components/PeripheralHardware.css 的
 *     .tape-machine / .tape-controls / .tape-key-icon / .tape-rewind-icon /
 *     .tape-record / .tape-stop-export / .tape-export /
 *     .tape-door(+::before/::after) / .tape-reel(+::after) /
 *     .tape-window / .tape-ribbon / @keyframes tape-ribbon-hum /
 *     @media (pointer: coarse)
 * =================================================================== */

/** Web: `const TAPE_POSITION_STEP_MS = 100`（位置/时长量化粒度 ms）。 */
private const val TAPE_POSITION_STEP_MS = 100f

/** Web: quantizeTapeMs(value) —— 非正/非有限归零，否则四舍五入到 100ms 步长。 */
private fun quantizeTapeMs(value: Int): Int {
    if (value <= 0) return 0
    return (Math.round(value / TAPE_POSITION_STEP_MS) * TAPE_POSITION_STEP_MS).toInt()
}

/** Web: `const TAPE_MS_PER_TURN = 1800`（走带 1800ms 卷盘转 360°）。 */
private const val TAPE_MS_PER_TURN = 1800f

/** Web: reelSizes(positionMs, durationMs) —— 面积等价 sqrt，左卷变小右卷变大。 */
private fun tapeReelSizes(position: Int, duration: Int): Pair<Float, Float> {
    if (duration <= 0) return 1f to 1f
    val ratio = (position.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
    val leftVolume = kotlin.math.sqrt(1f - ratio * 0.8f)
    val rightVolume = kotlin.math.sqrt(0.2f + ratio * 0.8f)
    return leftVolume to rightVolume
}

/**
 * 磁盘带仓门（Web: .tape-door）。
 *
 * CSS 几何（按 border-box 宽 w 的百分比）：
 *   - width 100%，aspect-ratio 100/64 → 高 = 0.64w；padding 0 5% 8%；gap 5%
 *   - border 2px #635c4e，border-radius 5px
 *   - 背景 linear-gradient(150deg, #4b4d43, #282a23 75%)；
 *     载入后 #5d6556 → #30352a 75%
 *   - 阴影 inset 0 2px 5px #151711, 0 1px #dfd5bc
 *   - ::before 内衬 inset 10% 6% 31%（上下按宽度算），边 1px #757264，
 *     圆角 3px，渐变 #625f51 → #414238
 *   - ::after 磁头舱 inset auto 21% 3px，height 18%（按包含块高度算，CSS 唯一按高度的纵向百分比），
 *     linear-gradient(#616052, #36372e)，clip-path polygon(13% 0,87% 0,100% 100%,0 100%)
 *   - 内部：flex 居中 gap 5%：左卷盘 / 走带窗 / 右卷盘
 *     .tape-reel flex 0 0 min(22px, 24%)（按包含块宽度百分比）aspect 1
 *     .tape-window flex 0 0 min(36px, 36%)，高 11px
 *
 * 用绝对定位 + 单个 Canvas 绘制，避免嵌套 Box.align 的 Row + Canvas 组合
 * （嵌套作用域的写法会出首帧闪退）。
 */
@Composable
private fun TapeDoor(
    loaded: Boolean,
    enabled: Boolean,
    reels: Pair<Float, Float>,
    turn: Float,
    ribbonPlaying: Boolean,
    doorW: Float,
    onClick: () -> Unit,
) {
    val boxH = doorW * 64f / 100f
    val shape = RoundedCornerShape(5.dp)
    Box(
        modifier = Modifier
            .size(doorW.dp, boxH.dp)
            /* Web: .tape-door:disabled 没有 opacity 样式（只有 .hardware-key / .tape-export 有）。 */
            /* box-shadow: 0 1px #dfd5bc —— 门外下缘 1px 米白高光线（无模糊，位移 1px）。
               放在 clip 之前画：整块向下偏 1dp 的圆角矩形，门本体(被 clip)盖住上面，
               只在门下缘露出 1px 亮线。 */
            .drawBehind {
                drawRoundRect(
                    color = Color(0xFFDFD5BC),
                    topLeft = Offset(0f, 1.dp.toPx()),
                    size = size,
                    cornerRadius = CornerRadius(5.dp.toPx()),
                )
            }
            .clip(shape)
            .clickable(enabled = enabled) { onClick() },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            /* 门底渐变 150deg：#4b4d43 → #282a23（75%）；载入 #5d6556 → #30352a。 */
            drawRoundRect(
                brush = Brush.linearGradient(
                    listOf(
                        if (loaded) Color(0xFF5D6556) else Color(0xFF4B4D43),
                        if (loaded) Color(0xFF30352A) else Color(0xFF282A23),
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(w * 0.75f, h),
                ),
                topLeft = Offset(0f, 0f),
                size = Size(w, h),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
            /* 门框 2px #635c4e。 */
            drawRoundRect(
                color = Color(0xFF635C4E),
                topLeft = Offset(0f, 0f),
                size = Size(w, h),
                cornerRadius = CornerRadius(5.dp.toPx()),
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
            )
            /* 顶部 inset 阴影：inset 0 2px 5px #151711（近似两段渐变）。 */
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF151711).copy(alpha = 0.55f), Color(0xFF151711).copy(alpha = 0f)),
                    startY = 0f,
                    endY = 5.dp.toPx(),
                ),
                topLeft = Offset(0f, 0f),
                size = Size(w, 5.dp.toPx()),
            )
            /* ::before 内衬 inset 10% 6% 18%（上下按宽度算）。
               内衬必须往下延展以包住两个卷轴：
               取 31% 时内衬底边在卷盘上方 10.4dp（doorW=122），卷盘下半截露在框外；
               18% 时内衬底 = 卷盘底 + 5.46dp，且与磁头舱梯形顶仍留 4.91dp。 */
            val inLeft = w * 0.06f
            val inRight = w * 0.06f
            val inTop = w * 0.10f
            val inBottom = w * 0.18f
            val innerW = w - inLeft - inRight
            val innerH = h - inTop - inBottom
            if (innerW > 0f && innerH > 0f) {
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF625F51), Color(0xFF414238)),
                        startY = inTop,
                        endY = inTop + innerH,
                    ),
                    topLeft = Offset(inLeft, inTop),
                    size = Size(innerW, innerH),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                )
                drawRoundRect(
                    color = Color(0xFF757264),
                    topLeft = Offset(inLeft, inTop),
                    size = Size(innerW, innerH),
                    cornerRadius = CornerRadius(3.dp.toPx()),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()),
                )
            }
            /* ::after 磁头舱梯形：inset: auto 21% 3px（左右按宽度）、height: 18%（按包含块高度 h）。 */
            val trayLeft = w * 0.21f
            val trayRight = w * 0.21f
            val trayH = h * 0.18f
            val trayBottom = h - 3.dp.toPx()
            val trayTop = trayBottom - trayH
            val trayW = w - trayLeft - trayRight
            if (trayW > 0f && trayH > 0f) {
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(trayLeft + trayW * 0.13f, trayTop)
                    lineTo(trayLeft + trayW * 0.87f, trayTop)
                    lineTo(w - trayRight, trayBottom)
                    lineTo(trayLeft, trayBottom)
                    close()
                }
                drawPath(
                    path,
                    Brush.verticalGradient(
                        listOf(Color(0xFF616052), Color(0xFF36372E)),
                        startY = trayTop,
                        endY = trayBottom,
                    ),
                )
            }
        }
        /* 门内内容：Web flex 居中 + gap 5%w，padding 0 5% 8%。
           卷盘 flex-basis min(22px,24%w)，走带窗 flex-basis min(36px,36%w) 高 11dp。
           用绝对定位避免嵌套 Box.align 作用域问题；尺寸都基于 doorW（dp）。 */
        val reelSize = minOf(22f, doorW * 0.24f).coerceAtLeast(6f)
        val windowW = minOf(36f, doorW * 0.36f).coerceAtLeast(8f)
        val gap = doorW * 0.05f
        /* CSS: flex 居中发生在 padding box 内；padding: 0 5% 8%（百分比按宽度算），
           所以横向可用区 [5%w, w-5%w]，纵向 [0, boxH - 0.08*doorW]。
           Web: justify-content:center + gap 5%w，三个子项（卷盘/窗/卷盘）整体居中。 */
        val padBottom = doorW * 0.08f
        val contentTop = (boxH - padBottom - 11f) / 2f
        /* 卷盘与走带窗要垂直居中对齐：
         * Web 版 .tape-door 是 display:flex + align-items:center —— 卷盘(高 reelSize)
         * 和走带窗(高 11px) 都以门内中线为准垂直居中。
         * 三者若都把 contentTop 当顶部 → 11px 的窗口中线比卷盘中线高
         * (reelSize - 11)/2，看起来偏上。所以把窗口下移半个差值，与卷盘中心对齐
         * （卷盘位置不动）。 */
        val windowTop = contentTop + ((reelSize - 11f) / 2f).coerceAtLeast(0f)
        val contentLeft = doorW * 0.05f
        val contentW = doorW * 0.90f
        val rowW = reelSize * 2f + windowW + gap * 2f
        val rowStart = contentLeft + ((contentW - rowW) / 2f).coerceAtLeast(0f)
        TapeReel(
            turn = turn,
            reelSize = reels.first,
            modifier = Modifier
                .offset(x = rowStart.dp, y = contentTop.dp)
                .size(reelSize.dp),
        )
        Box(
            modifier = Modifier
                .offset(x = (rowStart + reelSize + gap).dp, y = windowTop.dp)
                .width(windowW.dp)
                .height(11.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(
                    if (loaded) Brush.verticalGradient(listOf(Color(0xFF6E542E), Color(0xFF44361E)))
                    else Brush.verticalGradient(listOf(Color(0xFF23261F), Color(0xFF23261F))),
                )
                .border(1.dp, Color(0xFF727668), RoundedCornerShape(2.dp))
                /* Web .tape-window: box-shadow: inset 0 1px 3px #111 ——
                   走带窗是「凹进去」的玻璃窗，上沿必须有内阴影，否则跟门板齐平。 */
                .insetShadowTop(
                    alpha = 1f,
                    height = 3.dp,
                    shape = RoundedCornerShape(2.dp),
                    color = Color(0xFF111111),
                ),
        ) {
            if (loaded) {
                /* Web: .tape-ribbon 2px 横向三段渐变（#6e542e → #a8834a → #6e542e），
                   opacity .9；data-playing 时 tape-ribbon-hum 0.9s 轻微上下+亮度变化。 */
                val hum by rememberInfiniteTransition(label = "tape-ribbon-hum").animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(
                        animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                        repeatMode = RepeatMode.Reverse,
                    ),
                    label = "tape-ribbon-hum-phase",
                )
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            translationY = if (ribbonPlaying) (hum - 0.5f) * 1.2f else 0f
                            alpha = if (ribbonPlaying) 0.86f + hum * 0.14f else 0.9f
                        },
                ) {
                    val cy = size.height / 2f
                    val half = 1f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(Color(0xFF6E542E), Color(0xFFA8834A), Color(0xFF6E542E)),
                        ),
                        topLeft = Offset(0f, cy - half),
                        size = Size(size.width, half * 2f),
                    )
                }
            }
        }
        TapeReel(
            turn = turn,
            reelSize = reels.second,
            modifier = Modifier
                .offset(x = (rowStart + reelSize + gap + windowW + gap).dp, y = contentTop.dp)
                .size(reelSize.dp),
        )
    }
}

/** 磁带卷盘（Web .tape-reel）：repeating-conic-gradient(#3e3d32 0 36deg, #c6b692 36deg 60deg)，
 *  中心孔 inset 5px #252820，边 3px #6e6f60，scale 0.62+reelSize*0.38，rotate(turn)。 */
@Composable
private fun TapeReel(turn: Float, reelSize: Float, modifier: Modifier = Modifier) {
    /* CSS: transition: transform ... , scale 0.4s ease-out —— 带量变化时卷盘直径平滑变化。 */
    val scale by animateFloatAsState(
        targetValue = (reelSize.coerceIn(0f, 1f) * 0.38f) + 0.62f,
        animationSpec = tween(durationMillis = 400, easing = FastOutSlowInEasing),
        label = "tape-reel-scale",
    )
    Canvas(
        modifier = modifier
            .rotate(if (turn.isFinite()) turn else 0f)
            .scale(scale)
            .aspectRatio(1f),
    ) {
        val r = size.minDimension / 2f
        if (!r.isFinite() || r <= 0f) return@Canvas
        val d = density
        /* .tape-reel: repeating-conic-gradient(#3e3d32 0 36deg, #c6b692 36deg 60deg)
           → 每 60° 一段：0-36° 深色，36-60° 浅色。 */
        var start = -90f
        repeat(6) {
            drawArc(
                color = Color(0xFF3E3D32),
                startAngle = start,
                sweepAngle = 36f,
                useCenter = true,
                topLeft = Offset(size.width / 2f - r, size.height / 2f - r),
                size = Size(r * 2f, r * 2f),
            )
            drawArc(
                color = Color(0xFFC6B692),
                startAngle = start + 36f,
                sweepAngle = 24f,
                useCenter = true,
                topLeft = Offset(size.width / 2f - r, size.height / 2f - r),
                size = Size(r * 2f, r * 2f),
            )
            start += 60f
        }
        /* border: 3px solid #6e6f60 */
        drawCircle(
            color = Color(0xFF6E6F60),
            radius = (r - 1.5f * d).coerceAtLeast(0f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3f * d),
        )
        /* ::after inset 5px; border-radius:50%; background:#252820 */
        val holeR = (r - 5f * d).coerceAtLeast(0f)
        if (holeR > 0f) drawCircle(Color(0xFF252820), radius = holeR)
        /* box-shadow: 0 1px 3px #1117（下缘浅阴影） */
        drawArc(
            color = Color(0xFF111717).copy(alpha = 0.35f),
            startAngle = 20f,
            sweepAngle = 140f,
            useCenter = false,
            topLeft = Offset(size.width / 2f - r, size.height / 2f - r),
            size = Size(r * 2f, r * 2f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f * d),
        )
    }
}

/**
 * 磁带机面板（Web: PeripheralPanel.tsx 的 tape-device 段）。
 *
 * 状态轮询每 100ms 调一次 controller.tapeState()，推进卷盘转角：
 *   advance = position - lastPosition
 *   turn += advance * 360 / 1800（夹在 ±360）
 * 倒带 effect 只在 rewindUntil 期间运行（不再把 position 放进 effect key）。
 * 「载入」和「点带仓」都打开系统文件选择（音频 MIME，Web accept=.wav,.mp3,.ogg,.flac）。
 */
@Composable
fun TapePanel(controller: EmulatorController) {
    var tape by remember { mutableStateOf<EmulatorController.TapeState?>(null) }
    var lastPosition by remember { mutableIntStateOf(0) }
    /* Web 的转角 effect 依赖 [hasTape, tape.loaded]：loaded 一变就重建，angle 归 0、previous 重置。 */
    var lastLoaded by remember { mutableStateOf(false) }
    /* Web 的 tapeReady = App.tsx 里的 running（模拟器运行中）。controller.isRunning 是
       普通 getter 而非 Compose State，直接读 UI 不会随通电/暂停重组 —— 按「控制器字段
       必须经轮询 State 再喂 UI」走 100ms 轮询同步到本状态。 */
    var tapeReady by remember { mutableStateOf(false) }
    /* Web: --tape-turn-time，正向 36ms / 反向 220ms。 */
    var turnTarget by remember { mutableFloatStateOf(0f) }
    var turnTimeMs by remember { mutableIntStateOf(36) }
    var tapeLoading by remember { mutableStateOf(false) }
    var tapeError by remember { mutableStateOf<String?>(null) }
    var tapeExporting by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(controller) {
        while (true) {
            val next = runCatching { controller.tapeState() }.getOrNull()
            val loadedNow = next?.loaded == true
            if (loadedNow != lastLoaded) {
                /* Web effect 重建：angle = 0, previous = 当前位置（不产生一次跳转）。 */
                turnTarget = 0f
                lastPosition = next?.position ?: 0
                lastLoaded = loadedNow
            }
            if (next != null && next.loaded) {
                /* Web effect 在 !tape.loaded 时直接 return；未载入不推进转角。 */
                val advance = next.position - lastPosition
                if (advance != 0) {
                    /* Web: angle += Math.max(-360, Math.min(360, advance * 360 / TAPE_MS_PER_TURN)) */
                    turnTarget += (advance * 360f / TAPE_MS_PER_TURN).coerceIn(-360f, 360f)
                    turnTimeMs = if (advance < 0) 220 else 36
                    lastPosition = next.position
                }
            }
            /* Web refreshTape: positionMs = loaded ? quantizeTapeMs(tapePosition()) : 0（同理 durationMs）。 */
            tape = next?.let {
                if (it.loaded) it.copy(
                    position = quantizeTapeMs(it.position),
                    duration = quantizeTapeMs(it.duration),
                ) else it.copy(position = 0, duration = 0)
            }
            /* Web: tapeReady={running} —— 跟随模拟器运行态（开机/关机/暂停都会刷新）。 */
            tapeReady = runCatching { controller.isRunning }.getOrDefault(false)
            delay(100L)
        }
    }

    /* Web: machine.style.setProperty('--tape-turn-time', advance < 0 ? '220ms' : '36ms')
       —— 正向走带 36ms 转一格，倒带 seek 反向 220ms 转一格（视觉上是快速反转）。
       Compose 用 animateFloatAsState + tween(durationMillis = turnTimeMs) 复刻。 */
    val turn by animateFloatAsState(
        targetValue = turnTarget,
        animationSpec = tween(durationMillis = turnTimeMs, easing = LinearEasing),
        label = "tape-turn",
    )
    val tapePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            tapeLoading = true
            tapeError = null
            /* Web tapeLoad: const revision = ++tapeRevision.current，解码后核对 revision 未变。
               这里对应用「开始解码时的机型 revision」：解码期间若换了机型，载入应被拒绝。 */
            val revision = controller.machineRevision
            try {
                val pcm = withContext(Dispatchers.IO) { TapeAudio.decode(context, uri) }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "磁带"
                val error = runCatching { controller.tapeLoad(pcm, name, revision) }
                    .getOrElse { "载入磁带失败" }
                if (error != null) tapeError = error
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* Web tapeLoad catch: error.message 或 '无法读取磁带音频' */
                tapeError = "无法读取磁带音频"
            } finally {
                tapeLoading = false
            }
        }
    }

    val tapeExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mp4"),
    ) { uri ->
        if (uri == null) {
            tapeExporting = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            tapeExporting = true
            tapeError = null
            try {
                val recording = controller.tapeRecordingExport()
                if (recording == null) {
                    tapeError = "这次没有录到音频"
                } else {
                    val error = withContext(Dispatchers.IO) {
                        TapeExport.encodeToM4a(context, recording.pcm, controller.tapeRecordingRate(), uri)
                    }
                    if (error != null) tapeError = error
                    else controller.markTapeExported(recording)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* Web tapeExport catch: '导出 MP3 失败，录音仍在，可以重试' */
                tapeError = "导出失败，录音仍在，可以重试"
            } finally {
                tapeExporting = false
            }
        }
    }

    /* Web: tapeExport() 立刻 setTapeExporting(true) 且 tapeExportingRef 防重入。
       SAF 下选位置是异步的，所以 launch 前就置「导出中」，取消/完成后复位。 */
    fun beginTapeExport() {
        if (tapeExporting) return
        tapeExporting = true
        tapeError = null
        scope.launch {
            /* Web tapeExport: const addr = instance.tapeGetRecording(); if (!addr) { setTapeError('这次没有录到音频'); return; }
               先探一次，没录音就不弹选保存位置。 */
            val hasRecording = runCatching { controller.hasTapeRecording() }.getOrDefault(false)
            if (!hasRecording) {
                tapeError = "这次没有录到音频"
                tapeExporting = false
                return@launch
            }
            val launched = runCatching { tapeExportLauncher.launch("tape-${tapeFileStamp()}.m4a") }.isSuccess
            if (!launched) tapeExporting = false
        }
    }

    /* Web: useEmulator.ts tapeStop() —— 若停止时正在录音，停止成功后导出。
       顺序必须等 nativeTapeStop 在模拟线程执行完再读录音，否则导出可能读到的
       还是「正在录音」状态（tapeRecordingExport 会返回 null）。 */
    fun stopTape() {
        scope.launch {
            /* Web tapeStop: recording 与 stop 在同一时刻取，避免依赖 100ms 轮询的滞后状态。 */
            val (result, wasRecording) = controller.tapeStopAndWait()
            /* Web tapeStop: setTapeError(result === 0 ? '' : getError() || '无法停止磁带机') */
            tapeError = if (result == 0) null else controller.tapeStopError()
            if (wasRecording && result == 0) {
                beginTapeExport()
            }
        }
    }

    Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        val state = tape
        if (state == null) {
            /* 必须写成 if/else，不能用 `return@Column` 提前返回：
               Column 的 content lambda 是 @Composable 类型的函数，在它里面用标签
               提前 return 会跳过编译器生成的 endRestartGroup 收尾，导致 Composer
               的 group 栈失衡 → ComposerImpl.end → exitGroup → 空栈 pop
               抛 NoSuchElementException。而且 tape 初始就是 null，首帧必走这条分支。 */
            PeripheralNote("当前机型没有磁带机")
        } else {
        val tapeBusy = tapeLoading || state.recording || tapeExporting
        val tapeMoving = state.playing || state.recording
        val (leftReel, rightReel) = tapeReelSizes(state.position, state.duration)

        /* periph-head：标题 + 状态文字（Web: .panel-title + .periph-meta）。 */
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("磁带机", color = Color(0xFFE9EFF5), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    tapeLoading -> "载入中"
                    tapeExporting -> "导出中"
                    state.recording -> "录音中"
                    state.playing -> "播放中"
                    state.loaded -> "已载入"
                    else -> "未载入"
                },
                color = Color(0xFF9FB2BD),
                fontSize = 11.sp,
                modifier = Modifier.padding(start = 8.dp),
            )
        }

        /* .tape-machine：CSS grid 两列（minmax(0,122px) + minmax(0,1fr)），gap 8px，
           最少 94px 高，背景 linear-gradient(#c8c0ad,#a89d85)，边 #817864，圆角 6/4，
           padding 6px，box-shadow inset 0 1px #f1e6ce, 0 2px 4px #0008。 */
        val tapeShape = RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                /* 对齐 Web 立体感：
                   inset 0 1px #f1e6ce（顶部内高光） + 0 2px 4px #0008（外投影）。 */
                .shadow(2.dp, tapeShape)
                .clip(tapeShape)
                .background(
                    vg(listOf(Color(0xFFC8C0AD), Color(0xFFA89D85))),
                    tapeShape,
                )
                .drawBehind {
                    drawLine(
                        Color(0xFFF1E6CE),
                        Offset(1.dp.toPx(), 0.5f),
                        Offset(size.width - 1.dp.toPx(), 0.5f),
                        strokeWidth = 1f,
                    )
                }
                .border(1.dp, Color(0xFF817864), tapeShape)
                .padding(6.dp),
        ) {
            /* 两列：Web grid `minmax(0,122px) minmax(0,1fr)` gap 8px ——
               门列取满 122，右列 1fr 吃剩余；只有总宽减 gap 后不足 122 时门才收缩
               （1fr 列 min=0 会被先压）。 */
            val machineW = maxWidth.value
            val doorW = minOf(122f, (machineW - 8f).coerceAtLeast(60f))
            /* min-height 在 CSS 是 border-box（* { box-sizing: border-box }）含 padding 6px：
               @media (pointer: coarse) 102px -> 内容区 90dp；桌面 94px -> 82dp。
               安卓全部触摸屏，取 coarse 口径 90dp。 */
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 90.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TapeDoor(
                    loaded = state.loaded,
                    enabled = !tapeBusy,
                    reels = leftReel to rightReel,
                    turn = turn,
                    ribbonPlaying = tapeMoving,
                    doorW = doorW,
                    onClick = { tapePicker.launch(arrayOf("audio/*")) },
                )
                Spacer(Modifier.width(8.dp))
                /* 控制键区：Web 2 列 grid，gap 5px。HardwareKey 自带 end padding(5dp)
                   用来充当该 gap；录音态整行「停止并导出」跨两列。 */
                Column(
                    modifier = Modifier.weight(1f),
                ) {
                    Row(Modifier.fillMaxWidth()) {
                        HardwareKey(
                            text = "载入",
                            icon = "⏏",
                            onClick = { tapePicker.launch(arrayOf("audio/*")) },
                            enabled = !tapeBusy,
                            minHeight = 34.dp,
                            horizontalPadding = 2.dp,
                                bottomBorder = 3.dp,
                            modifier = Modifier.weight(1f),
                        )
                        HardwareKey(
                            text = "倒带",
                            icon = "◀◀",
                            iconSmall = true,
                            iconLetterSpacing = (-1).sp,
                            minHeight = 34.dp,
                            horizontalPadding = 2.dp,
                                bottomBorder = 3.dp,
                            onClick = {
                                scope.launch { controller.tapeRewind() }
                            },
                            enabled = !tapeBusy && state.loaded,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (state.recording) {
                        HardwareKey(
                            text = "停止并导出",
                            icon = "■",
                            onClick = { stopTape() },
                            record = true,
                            minHeight = 34.dp,
                            horizontalPadding = 2.dp,
                                bottomBorder = 3.dp,
                            /* Web .hardware-keys grid gap: 5px（纵向也 5）。 */
                            modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                        )
                    } else {
                        Row(Modifier.fillMaxWidth().padding(top = 5.dp)) {
                            HardwareKey(
                                text = if (state.playing) "停止" else "播放",
                                minHeight = 34.dp,
                                horizontalPadding = 2.dp,
                                bottomBorder = 3.dp,
                                icon = if (state.playing) "■" else "▶",
                                onClick = {
                                    scope.launch {
                                        if (state.playing) {
                                            tapeError = controller.tapeStop()
                                        } else {
                                            tapeError = controller.tapePlay()
                                        }
                                    }
                                },
                                enabled = !tapeBusy && state.loaded && tapeReady,
                                modifier = Modifier.weight(1f),
                            )
                            HardwareKey(
                                text = "录音",
                                icon = "●",
                                minHeight = 34.dp,
                                horizontalPadding = 2.dp,
                                bottomBorder = 3.dp,
                                onClick = {
                                    scope.launch {
                                        tapeError = controller.tapeRecord()
                                    }
                                },
                                enabled = !tapeBusy && tapeReady,
                                record = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        /* 提示行：录音中 / 重新导出 / 格式提示 / 错误。
           Web 的 .periph-hint 是 10px / line-height 1.5 / 色 var(--border-strong) #57616c；
           .tape-export 是 11px / #b8dbea（两者不同，不要混用）。 */
        val hintStyle = androidx.compose.ui.text.TextStyle(
            fontSize = 10.sp,
            lineHeight = 15.sp,
            color = Color(0xFF57616C),
        )
        when {
            state.recording -> Text(
                "在 BASIC 执行 SAVE，完成后停止并导出。",
                style = hintStyle,
                modifier = Modifier.padding(top = 4.dp),
            )
            state.saved -> Text(
                "重新导出 MP3",
                color = Color(0xFFB8DBEA),
                fontSize = 11.sp,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .alpha(if (tapeExporting) 0.6f else 1f)
                    .clickable(enabled = !tapeExporting) {
                        beginTapeExport()
                    },
            )
            else -> Text(
                "支持 WAV/MP3/OGG/FLAC 格式。",
                style = hintStyle,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (tapeError != null) {
            Text(
                tapeError!!,
                style = hintStyle,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        }
    }
}

/* ------------------------------------------------------------------ 滑动展开的下拉菜单 */

/** 下拉菜单：从触发框边缘向外展开（向下弹顶边固定往下长，向上弹底边固定往上长）。
 *
 *  所有下拉菜单（软盘、打印机、扩展槽、机型）共用这一套定位与动效。
 *  左边缘贴住触发框，横屏不越界；下方放不下才向上弹；内容超出可用空间就内部滚动。
 *
 *  @param expanded   用户意图（true=展开）
 *  @param onDismiss  点外部/返回键要收起（只负责把 expanded 置 false）
 *  @param anchorLeftPx / anchorTopPx / anchorBottomPx / anchorWidthPx
 *                      触发框在窗口中的像素矩形（来自触发框的 onGloballyPositioned）
 *  @param maxMenuHeightDp 菜单高度上限（dp）；实际高度按内容算，再受可用空间限制
 *  @param content     菜单内容（面板本身）
 */
@Composable
@OptIn(androidx.compose.animation.ExperimentalAnimationApi::class)
internal fun SlideMenuPopup(
    expanded: Boolean,
    onDismiss: () -> Unit,
    anchorLeftPx: Int,
    anchorTopPx: Int,
    anchorBottomPx: Int,
    anchorWidthPx: Int,
    maxMenuHeightDp: Dp = 420.dp,
    content: @Composable () -> Unit,
) {
    /* shown 与 expanded 分开：关闭时不能立刻卸载 Popup，否则退场动画播不到。
       等动画 idle 且 currentState=false 再卸载。 */
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) { if (expanded) shown = true }
    if (!shown) return

    val density = LocalDensity.current
    val gapPx = with(density) { 6.dp.roundToPx() }
    val maxMenuHeightPx = with(density) { maxMenuHeightDp.roundToPx() }
    val anchorWidthDp = with(density) { anchorWidthPx.toDp() }
    /* 菜单可用的最大宽度：触发框左缘到屏幕右缘，且不小于触发框宽。 */
    val menuMaxWidthDp = with(density) {
        (LocalConfiguration.current.screenWidthDp.dp - anchorLeftPx.toDp())
            .coerceAtLeast(anchorWidthDp)
    }

    /* 触发框用调用方给的矩形（anchorTopPx / anchorBottomPx / anchorLeftPx，来自
       触发框的 onGloballyPositioned）；可用高度取 Configuration.screenHeightDp
       （已扣系统栏，沉浸式全屏下等于可用高度；displayMetrics 在此会多算一个
       系统栏，导致高度上限偏大）。 */
    val screenHeightPx = with(density) {
        LocalConfiguration.current.screenHeightDp.dp.roundToPx()
    }
    val spaceAbove = anchorTopPx
    val spaceBelow = (screenHeightPx - anchorBottomPx).coerceAtLeast(0)

    /* 方向判据只用「放不放得下最大高度 maxMenuHeightPx」这种不依赖方向的量，
       否则和高度上限互相依赖（按向下算出的上限必然放得下 → 永远判向下）。
       下方放不下且上方更宽敞才向上弹。 */
    val openUpForHeight = spaceBelow < maxMenuHeightPx && spaceAbove > spaceBelow
    val availableHeightPx = if (openUpForHeight) {
        (spaceAbove - gapPx).coerceAtLeast(0)
    } else {
        (spaceBelow - gapPx).coerceAtLeast(0)
    }
    val menuHeightPx = minOf(maxMenuHeightPx, availableHeightPx, screenHeightPx)
    val menuHeightDp = with(density) { menuHeightPx.toDp() }

    // 首次组合先按可用空间选择动画方向，定位时再按窗口实际尺寸更新。
    val openUpState = remember(
        spaceAbove, spaceBelow, maxMenuHeightPx,
    ) { mutableStateOf(openUpForHeight) }
    val positionProvider = remember(
        anchorLeftPx, anchorTopPx, anchorBottomPx, gapPx,
        maxMenuHeightPx, anchorWidthPx, screenHeightPx,
    ) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width).coerceAtLeast(0)
                val need = popupContentSize.height
                /* 锚点全 0 说明 onGloballyPositioned 还没来（如旋转后），退回
                   anchorBounds，避免以 (0,0) 当锚点把菜单甩到屏幕顶部。 */
                val haveAnchor = anchorTopPx > 0 || anchorBottomPx > 0
                val top = if (haveAnchor) anchorTopPx else anchorBounds.top
                val bottom = if (haveAnchor) anchorBottomPx else anchorBounds.bottom
                val left = if (haveAnchor) anchorLeftPx else anchorBounds.left
                val x = left.coerceIn(0, maxX)
                /* 上下空间与 maxY 同取 windowSize（弹窗窗口高度）。 */
                val above = top
                val below = windowSize.height - bottom
                /* 方向判据与组合期同一个（放不下最大高度且上方更宽敞才向上），
                   不用 need —— 展开动画期间 need 是中间值，会先判成向下、再翻成
                   向上，菜单就从中途位置跳到上方（视觉上穿过框体）。 */
                val openUp = below < maxMenuHeightPx && above > below
                openUpState.value = openUp
                val yRaw = if (openUp) {
                    top - need - gapPx
                } else {
                    bottom + gapPx
                }
                val maxY = (windowSize.height - need).coerceAtLeast(0)
                val y = yRaw.coerceIn(0, maxY)
                if (BuildConfig.DIAGNOSTICS) DiagLog.i("SlideMenu",
                    "win=${windowSize.height} top=$top bottom=$bottom up=$openUp height=$need y=$y edge=${y + need}")
                return IntOffset(x, y)
            }
        }
    }

    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = expanded
    LaunchedEffect(visibleState.isIdle, visibleState.currentState) {
        if (visibleState.isIdle && !visibleState.currentState) shown = false
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        // 向上弹出时固定窗口尺寸，只在窗口内从底边揭开，避免逐帧移动窗口。
        val up = openUpState.value
        AnimatedVisibility(
            visibleState = visibleState,
            enter = fadeIn(tween(120)) + if (up) EnterTransition.None else expandVertically(
                animationSpec = tween(180, easing = FastOutSlowInEasing),
                expandFrom = Alignment.Top,
            ),
            exit = fadeOut(tween(110)) + if (up) ExitTransition.None else shrinkVertically(
                animationSpec = tween(140),
                shrinkTowards = Alignment.Top,
            ),
        ) {
            val reveal = if (up) {
                val fraction = transition.animateFloat(
                    transitionSpec = { tween(if (targetState == EnterExitState.Visible) 180 else 140) },
                    label = "menuReveal",
                ) { if (it == EnterExitState.Visible) 1f else 0f }
                Modifier.drawWithContent {
                    clipRect(top = size.height * (1f - fraction.value)) { this@drawWithContent.drawContent() }
                }
            } else Modifier
            /* Column 承载内容（多个选项列下去，Box 会全叠在同一位置）。
               宽度下限取触发框宽 —— 左右对齐；内容文字更长时才把菜单撑宽，
               上限是触发框左缘到屏幕右缘的剩余宽度。 */
            Column(
                reveal
                    .widthIn(min = anchorWidthDp, max = menuMaxWidthDp)
                    .width(androidx.compose.foundation.layout.IntrinsicSize.Max)
                    .heightIn(max = menuHeightDp)
                    .background(Color(0xFF232A32), RoundedCornerShape(4.dp))
                    .border(1.dp, PanelBorder, RoundedCornerShape(4.dp))
                    .verticalScroll(rememberScrollState()),
            ) {
                content()
            }
        }
    }
}

/* ------------------------------------------------------------------ 机型选择器 */

/** 机型选择器：选择框 + 「浏览」键，点击选择框弹出可滚动机型清单。 */
@Composable
fun MachinePicker(
    controller: EmulatorController,
    entries: List<MachineEntry>,
    onPicked: (MachineEntry) -> Unit,
    onBrowseLocal: () -> Unit = {},
    currentRomName: String? = null,
    currentFromLocal: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = if (currentFromLocal && !currentRomName.isNullOrEmpty()) currentRomName
    else entries.firstOrNull { it.file == controller.currentRomFile }?.label ?: "请选择机型或卡带"
    val groups = remember(entries) { MachineEntry.grouped(entries) }
    var anchorTopPx by remember { mutableIntStateOf(0) }
    var anchorBottomPx by remember { mutableIntStateOf(0) }
    var anchorLeftPx by remember { mutableIntStateOf(0) }
    var anchorWidthPx by remember { mutableIntStateOf(0) }

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).height(36.dp)
                    .onGloballyPositioned { coords ->
                        val position = coords.positionInWindow()
                        val top = position.y.toInt()
                        anchorLeftPx = position.x.toInt().coerceAtLeast(0)
                        anchorTopPx = top
                        anchorBottomPx = top + coords.size.height
                        anchorWidthPx = coords.size.width
                    }
                    .background(Color(0xFF222931), RoundedCornerShape(2.dp))
                    .border(1.dp, PanelBorder, RoundedCornerShape(2.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    label,
                    color = if (label == "请选择机型或卡带") Color(0xFF8A94A0) else Color(0xFFECF1F6),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HardwareKey("浏览", onBrowseLocal)
        }

        SlideMenuPopup(
            expanded = expanded,
            onDismiss = { expanded = false },
            anchorLeftPx = anchorLeftPx,
            anchorTopPx = anchorTopPx,
            anchorBottomPx = anchorBottomPx,
            anchorWidthPx = anchorWidthPx,
            maxMenuHeightDp = 420.dp,
        ) {
            /* 当前跑的是本地 ROM 时，列表最上面多出「本地 ROM」一组（对齐 Web 版
               SlideSelect 的 group: '本地 ROM'）。只显示当前这个文件名。 */
            if (currentFromLocal && !currentRomName.isNullOrEmpty()) {
                Text(
                    "本地 ROM",
                    color = LedAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { expanded = false }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        currentRomName,
                        color = Color(0xFFECF1F6),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            for ((group, groupEntries) in groups) {
                Text(
                    "内置 · $group",
                    color = LedAmber,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
                for (entry in groupEntries) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                expanded = false
                                onPicked(entry)
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            entry.label,
                            color = Color(0xFFECF1F6),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

/* -------------------------------------------------- 打印/导出小工具 */

private fun printPageBitmap(triple: Triple<Int, Int, ByteArray>): Bitmap? {
    val (width, height, data) = triple
    val stride = (width + 7) / 8
    if (data.size < stride.toLong() * height) return null
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565)
    val row = IntArray(width)
    for (y in 0 until height) {
        for (x in 0 until width) {
            val ink = (data[y * stride + x / 8].toInt() and (128 shr (x % 8))) != 0
            row[x] = if (ink) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        }
        bitmap.setPixels(row, 0, width, 0, y, width, 1)
    }
    return bitmap
}

internal fun writePrintPdf(pages: List<Triple<Int, Int, ByteArray>>, output: OutputStream) {
    val document = PdfDocument()
    try {
        pages.forEachIndexed { index, data ->
            val bitmap = printPageBitmap(data) ?: error("打印页解码失败")
            val landscape = bitmap.width > bitmap.height
            val width = if (landscape) 842 else 595
            val height = if (landscape) 595 else 842
            val scale = minOf(width / bitmap.width.toFloat(), height / bitmap.height.toFloat())
            val left = (width - bitmap.width * scale) / 2f
            val top = (height - bitmap.height * scale) / 2f
            val bounds = RectF(left, top, width - left, height - top)
            val page = document.startPage(
                PdfDocument.PageInfo.Builder(width, height, index + 1).create()
            )
            try {
                page.canvas.drawColor(android.graphics.Color.WHITE)
                page.canvas.drawBitmap(bitmap, null, bounds, Paint())
                document.finishPage(page)
            } catch (t: Throwable) {
                /* drawBitmap 抛异常后该 page 状态不确定，
                 * 再调 finishPage 本身也可能抛，从而**掩盖原始异常**
                 * （用户看到的是 PdfDocument 的错误而不是真实原因）。
                 * catch 里只记录、不 finish；未 finish 的页由 finally 的 close() 统一收尾。 */
                android.util.Log.w("PeripheralPanels", "PDF 页面绘制失败: ${t.message}")
                throw t
            }
        }
        document.writeTo(output)
    } finally {
        document.close()
    }
}

internal fun tapeFileStamp(): String =
    java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
