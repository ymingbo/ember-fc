package com.ymingbo.ember

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.text.ClickableText
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 关于窗口（安卓版）。
 *
 * 先生 2026-12-18：「顶栏右边要显示关于」。
 * 内容与 Web 版 `components/AboutDialog.tsx` 保持同一口径 —— 版本号、作者联系方式、
 * 开源地址、上游移植声明，一个不少。
 *
 * 与 Web 版一致的信息（**勿改，改了要和 Web 版同步**）：
 *   · 上游项目 https://github.com/sungbindev/Ember
 *   · 本项目   https://github.com/ymingbo/ember-fc
 *   · 作者 ymb / ymingbo@qq.com / QQ 79771524
 *
 * 安卓端额外标明这是**原生版本**，避免用户和网页版混淆。
 */

/** 本项目开源地址。 */
private const val PROJECT_URL = "https://github.com/ymingbo/ember-fc"

/** 上游项目地址。移植声明必须指向这个仓库，不要改。 */
private const val UPSTREAM_URL = "https://github.com/sungbindev/Ember"

/**
 * 显示关于窗口。
 *
 * @param version 显示用版本号；传空时只显示 "Ember FC"。
 * @param onClose 关闭回调。
 */
@Composable
fun AboutDialog(version: String, onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            // 铺满全屏（含系统栏区域）：否则横屏时 Dialog Window 受平台
            // 默认尺寸/系统栏影响，fillMaxSize 的点击层盖不满，外圈会露出来。
            decorFitsSystemWindows = false,
        ),
    ) {
        // 🔴 2026-12-19 先生反馈「关于弹窗全透明，要半透明模糊」。
        //
        // 原因：面板背景用的渐变里，`PanelHighlightEnd` 的 alpha 是 0x00（全透明），
        // 弹窗尺寸小、又直接压在模拟器画面上，透明那一段就把画面透出来了，
        // 看着像没背景。
        //
        // 历史沿革（最终形态见下面 Box 的注释）：
        //   v1 → 整层 62% 黑遮罩 + 窗口内 RenderEffect 模糊
        //   v2 → 模糊搬到 MainActivity 主界面层（Dialog 是独立 Window，
        //        窗口内怎么加模糊都碰不到背后的主界面）：showAbout 时主界面
        //        Modifier.blur(2.dp) + PixelCopy 截图 blur(12dp) 动态刷新
        //   v3 → 删掉那层 62% 黑遮罩（横屏时它没铺满全屏，露一圈很难看）
        // 现在：模糊全部由主界面那一层负责，Dialog 里只剩「关于面板」本身。
        Box(
            modifier = Modifier
                .fillMaxSize()
                // 🔴 2026-12-22 先生：「横屏时关于框和背景之间还有一层半透明框，
                // 而且这个框没覆盖全屏，很难看 —— 移除该框，直接在模糊的背景上
                // 叠加关于弹窗就行」。
                // 之前这里铺的是 62% 黑遮罩（对齐 Web 版 .about-mask）。现在删掉：
                // 底下的主界面已经有动态模糊（PixelCopy 截图 + blur 12dp），
                // 不需要再压这一层暗膜。只保留点击层，点外部关闭。
                .clickable(onClick = onClose),
            contentAlignment = Alignment.Center,
        ) {
        Column(
            modifier = Modifier
                .padding(20.dp)
                // 宽屏/横屏下别拉成一整行，限个最大宽度更像对话框。
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                // 🔴 2026-12-19 第三次修：上一版在这里加了 BlurEffect，结果
                // **把弹窗自己的内容（标题、文字、按钮）也一起模糊了**，
                // 而且遮罩铺满全屏，看起来就是「整屏模糊、连关于窗口都糊了」。
                // BlurEffect 作用于整个 layer 的所有子内容，不能这么用。
                // 现在去掉模糊，只保留半透明底色 —— 透过去还是能看出底下画面，
                // 但字是清晰的。
                .clip(RoundedCornerShape(12.dp))
                .background(
                    // 上沿保留一点高光，但整体是**不透明 Panel 打底 + 半透明叠色**，
                    // 不再让全透明的色标把画面漏出来。
                    Brush.linearGradient(
                        colors = listOf(
                            // 面板本体 88% 不透明：透过去能看到一点底下画面（半透明感），
                            // 但文字对比度足够、不会看花。
                            MachineSkin.Panel.copy(alpha = 0.94f),
                            MachineSkin.Panel.copy(alpha = 0.88f),
                            MachineSkin.Panel.copy(alpha = 0.88f),
                        ),
                    ),
                )
                .border(1.dp, MachineSkin.BorderSide.copy(alpha = 0.85f), RoundedCornerShape(12.dp))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            /* ---------------- 标题行：品牌 + 版本 + 关闭 ---------------- */
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "Ember FC",
                            color = MachineSkin.TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.0.sp,
                            maxLines = 1,
                        )
                        if (version.isNotEmpty()) {
                            Text(
                                text = "  v$version",
                                color = MachineSkin.Accent,
                                fontSize = 12.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(start = 4.dp, bottom = 2.dp),
                            )
                        }
                    }
                    Text(
                        text = "安卓原生版学习机 / FC 模拟器",
                        color = MachineSkin.TextMuted,
                        fontSize = 11.sp,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                // 关闭 ×：文字按钮，点内容区不会误关（Dialog 的 dismiss 只在点外部触发）。
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { UiSfx.click(context); onClose() }
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text("×", color = MachineSkin.TextMuted, fontSize = 20.sp)
                }
            }

            /* ---------------- 信息行 ---------------- */
            AboutRow("作者", "ymb")
            AboutRow("邮箱", "ymingbo@qq.com")
            AboutRow("开源地址", PROJECT_URL.replace("https://", ""))

            // 最后一行说明：移植声明 + 许可证信息（与 Web 版 AboutDialog.tsx 同一口径）。
            // 行内链接用 ClickableText + pushStringAnnotation（Compose 1.6 可用；
            // LinkAnnotation 要 1.7+）。
            AboutNote(
                buildAnnotatedString {
                    append("本模拟器移植自 ")
                    withLink(UPSTREAM_URL, "sungbindev/Ember")
                    append(" 开源项目，基于 GPL-3.0 授权发布。完整许可与第三方版权声明见 ")
                    withLink(PROJECT_URL, "项目仓库")
                    append("。")
                },
            )

            /* 关于框里不再有诊断日志区块（先生 2026-12-25：「测试正常，可以撤掉
             * 关于里面的诊断日志了」）。日志排查已完成，界面恢复干净。 */
        }
        }   // Box
    }
}

/** 一条「标签 — 值」信息行，标签定宽对齐，值可换行。 */
@Composable
private fun AboutRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = label,
            color = MachineSkin.TextMuted,
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier.widthIn(min = 56.dp),
        )
        Text(
            text = value,
            color = Color(0xFFE7EDF4),
            fontSize = 12.sp,
            maxLines = 2,
        )
    }
}


/** 在 [AnnotatedString] 里插一段带链接样式的文字（Compose 1.6 用 ClickableText 方案）。 */
private fun AnnotatedString.Builder.withLink(url: String, label: String) {
    pushStringAnnotation(tag = LINK_TAG, annotation = url)
    withStyle(
        SpanStyle(
            color = Color(0xFF7FB3E8),
            textDecoration = TextDecoration.Underline,
        ),
    ) {
        append(label)
    }
    pop()
}

/** ClickableText 用的注解标签。 */
private const val LINK_TAG = "about-link"

/**
 * 最后一段说明文字（移植声明 + 许可证信息）。
 *
 * 与 Web 版 `AboutDialog.tsx` 的 `.about-note` 同一口径、同一格式：
 * 纯说明文字 + 行内可点链接。
 */
@Composable
private fun AboutNote(text: AnnotatedString) {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    ClickableText(
        text = text,
        style = androidx.compose.ui.text.TextStyle(
            color = MachineSkin.TextMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp,
        ),
        modifier = Modifier.padding(top = 10.dp),
        onClick = { offset ->
            text.getStringAnnotations(LINK_TAG, offset, offset).firstOrNull()?.let { anno ->
                runCatching { uriHandler.openUri(anno.item) }
            }
        },
    )
}
