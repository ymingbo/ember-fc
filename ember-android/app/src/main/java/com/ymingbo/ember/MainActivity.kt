package com.ymingbo.ember

import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.unit.Constraints
import android.content.res.Configuration
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.draw.drawWithCache

/**
 * App 版本号（关于弹窗显示用）。
 *
 * 读 BuildConfig.APP_VERSION（由 app/build.gradle 的 buildConfigField 注入），
 * 版本号**只有 gradle 一处真源** —— 不能手抄常量，否则发布时容易漏改。
 */
/**
 * 关于弹窗显示的版本串。
 *
 * 测试版把版本号打在关于框里，测试号跟在正式版本号后面，与打包文件名规范
 * （package-apk.py 头注释）一致：
 *   正式包  EmberFC-android-v{versionName}.apk
 *   测试包  EmberFC-android-v{versionName}-test-v{versionCode}.apk
 * 所以关于框里：
 *   正式版 → 1.5.1
 *   测试版 → 1.5.1-test-v131
 *
 * 判测试版要用构建时注入的正式发布标志 BUILD_RELEASE（EMBER_RELEASE=1，与 Web 版
 * `__EMBER_RELEASE__` 同一口径），**不能用 BUILD_TYPE == "debug"**：发布的 APK
 * 本身就是 debug 变体（保留 -g 调试符号、C++ 按 -O3 编）。
 */
val APP_VERSION: String =
    if (BuildConfig.BUILD_RELEASE == "1") {
        BuildConfig.APP_VERSION
    } else {
        "${BuildConfig.APP_VERSION}-test-v${BuildConfig.VERSION_CODE}"
    }

/**
 * 3D 电视机网格（含底部控制面板）的宽高比。
 *
 * 与 Web 版 EmulatorCanvas.tsx:212 的 `TV_ASPECT = 2.0722 / 1.8434` 同值：
 * 网格实测宽 2.0722（X ±1.0361）、高 1.8434（Y +0.8294 ~ -1.014，含面板到 -1.014）。
 * 3D 容器的 aspectRatio 与 TvRenderer 里的投影都必须是这个值，否则电视会被拉伸或留大边。
 */
private const val TV_GRID_ASPECT = 2.0722f / 1.8434f

/**
 * 阶段 1-3：开机画面 + 触控鼠标 + 键盘输入 + 音频。
 *
 * - 画面：模拟线程 60fps 跑帧，界面把帧缓冲转成 Bitmap 显示（等比放大）。
 * - 触控：按下/移动/抬起映射到 256x240 帧坐标的鼠标事件（裕兴鼠标是绝对坐标）。
 * - 键盘：隐藏输入框接收软键盘与物理键盘事件，映射成核心认识的按键码。
 * - 音频：模拟线程每帧取采样写入 AudioTrack。
 */
class MainActivity : ComponentActivity() {

    private lateinit var controller: EmulatorController

    /**
     * 键盘输入框当前是否持有焦点。
     *
     * 为 true 时 dispatchKeyEvent 必须把按键**全部放行**给输入法——
     * 输入法要先拿到按键才能组合出文字（这是它存在的意义）。
     * Activity 层抢先吞掉按键，输入法就永远无法上屏，这是之前键盘无效的真因之一。
     */
    @Volatile
    private var keyboardInputFocused = false

    /**
     * 系统输入法此刻**真实**是否可见。
     *
     * 右端那颗键不能只盲翻 imeOn 布尔量：用户按返回键收起键盘后 imeOn 仍是 true，
     * 第一下被当作「收起」（无效），第二下才真呼出 → 要点两次。
     *
     * 用 core 的 ViewCompat 监听 decorView 的 insets 分发读 ime 可见性 ——
     * 本窗口是 adjustNothing，Compose 的 WindowInsets.isImeVisible 读不到。
     */
    val imeVisible = androidx.compose.runtime.mutableStateOf(false)

    /** 由界面里的隐藏输入框回调，同步焦点状态。 */
    fun setKeyboardInputFocused(focused: Boolean) {
        keyboardInputFocused = focused
    }

    /**
     * 全屏开关：隐藏/恢复状态栏与导航栏。
     *
     * 用旧的 setSystemUiVisibility（API 16 起一直有效）而不是 WindowInsetsControllerCompat，
     * 是为了不额外依赖 androidx.core 的版本，且 IMMERSIVE_STICKY 在各代系统上行为稳定。
     * 退出全屏直接置 SYSTEM_UI_FLAG_VISIBLE 恢复默认；不碰 requestedOrientation，
     * 自动旋转（fullSensor）保持原样。
     */
    fun setImmersiveFullscreen(enabled: Boolean) {
        val decor = window.decorView
        decor.systemUiVisibility = if (enabled) (
            android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            or android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        ) else android.view.View.SYSTEM_UI_FLAG_VISIBLE
    }

    /**
     * 键盘事件在这里统一拦截（等价 Web 版的 window keydown 监听）。
     *
     * Compose 的 onPreviewKeyEvent 只在焦点链上有焦点时触发，隐藏输入框未必拿得到
     * 焦点，键盘会完全失效——所以用 Activity 的 dispatchKeyEvent 兜住所有按键。
     */
    /** 全屏状态（Compose 层同步过来）：BACK/Esc 在全屏时要拦下来，不能退出应用。 */
    @Volatile
    private var fullscreenActive = false

    fun setFullscreenActive(active: Boolean) {
        fullscreenActive = active
        registerBackInvoked(active)
    }

    /**
     * API 33+ 预测性返回：注册 OnBackInvokedCallback 后 back 由这里接管。
     * 全屏时一律退出全屏（不 finish Activity）。
     * 没注册时系统会直接 finish Activity —— 而实体键盘 Esc 被系统当
     * 「Go Back」热键处理时走的就是 back 流程，所以必须兜住这一层。
     */
    private var backCallback: Any? = null

    private fun registerBackInvoked(enable: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        runCatching {
            val dispatcher = onBackInvokedDispatcher
            if (enable) {
                if (backCallback != null) return
                val cb = android.window.OnBackInvokedCallback {
                    onLongPressEscape?.invoke()
                }
                dispatcher.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb
                )
                backCallback = cb
            } else {
                val cb = backCallback as? android.window.OnBackInvokedCallback ?: return
                dispatcher.unregisterOnBackInvokedCallback(cb)
                backCallback = null
            }
        }
    }

    /** 长按 Esc（全屏下）要退出全屏 —— Compose 侧注入回调。 */
    var onLongPressEscape: (() -> Unit)? = null

    /** Esc 按下时刻（长按计时用）；0 = 没有按住。 */
    private var escapeDownAt = 0L
    /** Esc 长按阈值（毫秒）。 */
    private val escapeLongPressMs = 600L

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val emu = controller
        /* 全屏时的 BACK：直接退出全屏，不再交给系统。
           实体键盘的 Esc 在 Android 上被系统改写成 KEYCODE_BACK 之后才送进来
           （日志实测：kc=4，且一次按键就成对给出 press+release，间隔 1ms），
           所以这里统一按「退出全屏」处理 —— 不 super 就不会走 back 流程
           finish Activity，也就不可能退回桌面。
           系统返回键/导航栏返回同样落在这里，全屏下也是退出全屏。 */
        if (fullscreenActive && event.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            if (event.action == android.view.KeyEvent.ACTION_UP) {
                runCatching { onLongPressEscape?.invoke() }
            }
            return true
        }
        if (fullscreenActive && event.keyCode == android.view.KeyEvent.KEYCODE_ESCAPE) {
            /* 正常 Esc：长按退出全屏；短按照常送给核心（模拟器响应）。
               长按松开时退出全屏，不把这次 Escape 送给核心。 */
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) escapeDownAt = android.os.SystemClock.uptimeMillis()
                return true
            }
            if (event.action == android.view.KeyEvent.ACTION_UP) {
                val held = android.os.SystemClock.uptimeMillis() - escapeDownAt
                escapeDownAt = 0L
                if (held >= escapeLongPressMs) {
                    runCatching { onLongPressEscape?.invoke() }
                } else if (emu.handle != 0L) {
                    emu.sendKey("Escape", true)
                    emu.simHandler.postDelayed({ emu.sendKey("Escape", false) }, 120)
                }
                return true
            }
            return true
        }
        if (emu.handle != 0L) {
            // **键盘打开时必须把按键全部放行给输入法**：Activity 层先于输入法拿到事件，
            // 若无条件把能映射的按键吞掉（return true），输入法永远收不到按键 →
            // 拼不出字 → onValueChange 永远不触发。
            //
            // 分工：
            //   · 键盘打开（输入框获得焦点）：一律 super，交给输入法组合出文字，
            //     再由 BasicTextField 的 onValueChange 逐字符转发给核心。
            //   · 键盘关闭：活动窗口里没有输入框在处理输入，这里直接映射发送——
            //     支持蓝牙键盘 / 车机按键，也不受输入法影响。
            if (keyboardInputFocused) {
                // 删除键必须单独拦下来转给核心：键盘打开时按键全部放行给输入法，
                // 输入法提交的是**文本变化**而不是 KeyEvent，核心一个按键都收不到 →
                // 退格永远无效。core 认 "Backspace"（键位表在 (1,6)）、"Delete" 在 (5,5)，
                // 其余按键仍照旧放行给输入法。
                if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                    (event.keyCode == android.view.KeyEvent.KEYCODE_DEL ||
                     event.keyCode == android.view.KeyEvent.KEYCODE_FORWARD_DEL)
                ) {
                    val delCode = if (event.keyCode == android.view.KeyEvent.KEYCODE_FORWARD_DEL) {
                        "Delete"
                    } else {
                        "Backspace"
                    }
                    emu.sendKey(delCode, true)
                    emu.simHandler.postDelayed({ emu.sendKey(delCode, false) }, 120)
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            val code = codeOf(event.keyCode)
            if (code != null) {
                // 功能键（Esc/Tab/Ctrl/Alt 等）按下即松开：系统输入法不派发这些键，
                // 必须自己补「按下 + 松开」这一对（与 Web 版 tapFuncKey 同）。
                val isFunction = code in setOf(
                    "Escape", "Tab", "ControlLeft", "ControlRight", "AltLeft", "AltRight",
                    "Backspace", "Enter",
                )
                when (event.action) {
                    android.view.KeyEvent.ACTION_DOWN -> {
                        emu.sendKey(code, true)
                        if (isFunction) {
                            emu.simHandler.postDelayed({ emu.sendKey(code, false) }, 120)
                        }
                    }
                    android.view.KeyEvent.ACTION_UP -> {
                        if (!isFunction) emu.sendKey(code, false)
                    }
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        controller = EmulatorController(this)
        // 外设机械音效（软驱/打印机/磁带/马达）：素材与 Web 版同一份 mechanical.wav。
        // 挂在控制器上，这样面板关着时软驱转动、打印机打印照样有声音。
        controller.sfx = PeripheralSound.get(this)
        // 界面音效（按钮/开关/档位）：启动时先建好并预加载音效。
        // SoundPool.load 是异步的，等到第一次点击才建会来不及（第一次点击没声）。
        UiSfx.get(this)
        // 应用内诊断日志：真机上不便接 adb 时，可在「关于」里一键复制 / 保存成 .log。
        if (BuildConfig.DIAGNOSTICS) DiagLog.init(this)
        // 启动默认不开机，选机型后才自动开机：交给 MachinePicker ——
        // 选中机型 → entry.loadInto() 内部完成载 ROM + nativePowerOn + 首帧，
        // 音频随之上电后创建。启动瞬间不一口气做「载 ROM + 上电 + 跑首帧 + 建音频」四件事。
        controller.start()
        // 串口桥（阶段 5）：状态文字由界面轮询 modem.statusText，不走跨线程回调。
        controller.initModem { _, _ -> }
        // 触控与外设面板都会抢焦点：焦点一旦被按钮拿走，键盘事件就送不进核心。
        // 这里让窗口默认不可聚焦（按钮用 focusable=false 保持不抢焦点）。
        //
        // 呼出手机键盘时画面保持不动，键盘直接覆盖在上面。
        //
        // 不用 SOFT_INPUT_ADJUST_RESIZE（不指定时的默认值）：输入法一弹出，系统把
        // 窗口可用高度**收缩掉键盘那一段**，Compose 拿到的 constraints 变矮，
        // 顶栏/画面/功能键栏/面板一起被压 —— 顶栏被推出可见区、画面被挤扁，
        // 画面比例和面板按键位置全跟着跳一下。宽屏手机上尤其明显。
        //
        // 用 SOFT_INPUT_ADJUST_NOTHING：
        //   · 窗口高度**完全不变**，顶栏、画面、面板原地不动
        //   · 输入法以 Overlay 方式画在最上层，直接盖住它下面那块
        //   · 模拟器画面本来就是 SurfaceView 独占输出 + Compose 面板叠加，
        //     根本不需要「看见输入框」—— 输入框是 1dp 全透明的，
        //     键盘盖住画面完全不影响使用
        //
        // 不用 ADJUST_PAN：它会把整个窗口往上平移来给出键盘位置，顶栏同样会跑出屏幕。
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        // imeVisible 的真实值来源：直接监听 decorView 的 WindowInsets。
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(window.decorView) { _, insets ->
            runCatching {
                imeVisible.value = insets.isVisible(androidx.core.view.WindowInsetsCompat.Type.ime())
            }
            insets
        }
        // 主动请求一次分发，保证 listener 立刻被调用、拿到初始状态。
        runCatching { androidx.core.view.ViewCompat.requestApplyInsets(window.decorView) }
        // 保留 Compose 默认的输入法宿主，捕获监听由窗口和焦点画面共用。
        windowCaptureRoot = WindowCaptureRoot(window.decorView)
        setContent {
            MaterialTheme {
                EmulatorScreen(
                    controller = controller,
                    onInputFocusChanged = { focused -> setKeyboardInputFocused(focused) },
                    imeVisible = imeVisible.value,
                )
            }
        }
    }

    private var windowCaptureRoot: WindowCaptureRoot? = null
    private var captureView: EmulatorSurfaceView? = null

    fun attachCaptureSurface(view: EmulatorSurfaceView) {
        captureView = view
        view.captureHost = windowCaptureRoot
        windowCaptureRoot?.attach(view)
        view.onRequestExitFullscreen = { onLongPressEscape?.invoke() }
    }

    fun configureCapture(full: Boolean, modal: Boolean) {
        windowCaptureRoot?.configure(full, modal)
    }

    override fun onDestroy() {
        super.onDestroy()
        controller.shutdown()
    }

    override fun onPointerCaptureChanged(hasCapture: Boolean) {
        windowCaptureRoot?.changed(hasCapture)
    }

    override fun dispatchGenericMotionEvent(event: android.view.MotionEvent): Boolean {
        val host = windowCaptureRoot
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE_RELATIVE) &&
            host?.receive(event) == true) return true
        if (!fullscreenActive && host?.captured() != true && event.isFromSource(android.view.InputDevice.SOURCE_MOUSE)) {
            captureView?.onWindowHover(event)
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onPause() {
        windowCaptureRoot?.release()
        super.onPause()
        controller.pauseAudio()
    }

    override fun onResume() {
        super.onResume()
        controller.resumeAudio()
    }
}

/** Android 按键码 → 核心认识的按键码（浏览器 e.code 风格，与 Web 版一致）。 */
private fun codeOf(keyCode: Int): String? = when (keyCode) {
    in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z -> "Key${'A' + (keyCode - KeyEvent.KEYCODE_A)}"
    in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> "Digit${keyCode - KeyEvent.KEYCODE_0}"
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> "Enter"
    KeyEvent.KEYCODE_DEL -> "Backspace"
    KeyEvent.KEYCODE_FORWARD_DEL -> "Delete"
    KeyEvent.KEYCODE_SPACE -> "Space"
    KeyEvent.KEYCODE_DPAD_UP -> "ArrowUp"
    KeyEvent.KEYCODE_DPAD_DOWN -> "ArrowDown"
    KeyEvent.KEYCODE_DPAD_LEFT -> "ArrowLeft"
    KeyEvent.KEYCODE_DPAD_RIGHT -> "ArrowRight"
    KeyEvent.KEYCODE_ESCAPE -> "Escape"
    KeyEvent.KEYCODE_TAB -> "Tab"
    KeyEvent.KEYCODE_PAGE_UP -> "PageUp"
    KeyEvent.KEYCODE_PAGE_DOWN -> "PageDown"
    KeyEvent.KEYCODE_SHIFT_LEFT -> "ShiftLeft"
    KeyEvent.KEYCODE_SHIFT_RIGHT -> "ShiftRight"
    KeyEvent.KEYCODE_CTRL_LEFT -> "ControlLeft"
    KeyEvent.KEYCODE_PERIOD -> "Period"
    KeyEvent.KEYCODE_COMMA -> "Comma"
    KeyEvent.KEYCODE_SLASH -> "Slash"
    KeyEvent.KEYCODE_MINUS -> "Minus"
    KeyEvent.KEYCODE_EQUALS -> "Equal"
    in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F10 -> "F${keyCode - KeyEvent.KEYCODE_F1 + 1}"
    else -> null
}

@OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
/**
 * 请求把系统输入法呼出来。
 *
 * Compose 的 keyboard?.show() 依赖焦点就位；个别情况下会被系统忽略，
 * 所以同时用 InputMethodManager.showSoftInput 兜一道（两条路径都无害）。
 */
private fun showIme(
    keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
    context: android.content.Context,
    view: android.view.View,
) {
    keyboard?.show()
    runCatching {
        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
        imm.showSoftInput(view, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }
}

@Composable
private fun EmulatorScreen(
    controller: EmulatorController,
    onInputFocusChanged: (Boolean) -> Unit = {},
    imeVisible: Boolean = false,
) {
    var error by remember { mutableStateOf("") }
    var keyboardOn by remember { mutableStateOf(false) }
    /* 系统输入法开关 —— 只由功能键栏右端那颗键切换（照 Web 版 imeOpen）。
       与 keyboardOn 分离：keyboardOn 管「功能键栏在不在」，
       imeOn 管「系统键盘弹没弹出来」。合并成一个就会出现
       「点右端键把整排功能键也关了」的错误行为。 */
    var imeOn by remember { mutableStateOf(false) }
    /* 点「呼出键盘」时自增，强制重启 LaunchedEffect：
       imeOn 已经是 true 时再赋 true 不算状态变化，效果不会重跑（键盘已被
       系统收起过就会卡在这个状态）。 */
    var imeTick by remember { mutableIntStateOf(0) }
    // 关于弹窗开关（顶栏右边有「关于」入口）。
    var showAbout by remember { mutableStateOf(false) }
    /* 关于弹窗打开时，模拟器画面「冻结并模糊」用的截图。
       (为什么不是 Modifier.blur)：画面是 EmulatorSurfaceView —— SurfaceView 的
       Surface 由独立合成层输出，Compose 的 Modifier.blur 画不到它上面
       （只有画面之外的地方会模糊）。
       做法：showAbout 变真时用 PixelCopy 拍下当前一帧 → 把这张位图贴在画面位置上
       加 blur → 视觉上就是「画面被冻住并糊了」。 */
    var aboutShot by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    /* 触屏双手柄开关。照 Web 版 `showTouchControls`：默认关，
       由顶栏「手柄」按钮切换。收起时必须把按键全松掉，否则隐藏那一刻
       正被按住的方向会一直生效。 */
    var padOn by remember { mutableStateOf(false) }
    /* 全屏开关。由顶栏按钮切换，
       LaunchedEffect 把状态送到 Activity 的 setImmersiveFullscreen，
       避免在 Composable 里直接持有 Activity 引用去调。 */
    var fullscreenOn by remember { mutableStateOf(false) }
    LaunchedEffect(padOn) {
        if (!padOn) {
            controller.releasePad(1)
            controller.releasePad(2)
        }
    }
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    // LaunchedEffect 里不能调 @Composable，先在这里取好 Compose 根 View。
    val composeView = LocalView.current

    /**
     * 浏览本地 ROM：系统文件选择器选 .nes/.rom/.bin，读成字节交给核心。
     * 照 Web 版 `App.tsx` 的 `romFileRef` + `handleLoadRom`：
     * accept 放 .nes/.rom/.bin 三类，选中后按文件名登记来源，
     * 下拉框与 rom-line 才会显示「本地」徽章。
     */
    val romContext = androidx.compose.ui.platform.LocalContext.current
    val switchScope = rememberCoroutineScope()
    var switchAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var switchCheck by remember { mutableStateOf<EmulatorController.SwitchCheck?>(null) }
    var switchRevision by remember { mutableLongStateOf(0L) }
    var switchBusy by remember { mutableStateOf(false) }
    var switchNotice by remember { mutableStateOf("") }

    fun finishSwitch(proceed: Boolean) {
        if (proceed) switchAction?.invoke()
        if (switchCheck?.resumeAfter == true) controller.resumeAfterMachineSwitch(switchRevision)
        switchAction = null
        switchCheck = null
        switchNotice = ""
    }

    fun requestSwitch(load: () -> Unit) {
        if (switchBusy || switchAction != null) return
        switchBusy = true
        switchScope.launch {
            try {
                val check = controller.prepareMachineSwitch()
                if (check.blocked) {
                    switchNotice = "软驱正在工作，请稍后再切换机型。"
                } else if (check.needsConfirmation) {
                    switchRevision = controller.machineRevision
                    switchAction = load
                    switchCheck = check
                } else {
                    load()
                }
            } catch (t: Throwable) {
                switchNotice = "切换机型失败：${t.message ?: "未知错误"}"
            } finally {
                switchBusy = false
            }
        }
    }

    val saveSwitchFolder = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree(),
    ) { folder ->
        val check = switchCheck
        if (folder == null || check == null) {
            switchBusy = false
            return@rememberLauncherForActivityResult
        }
        switchScope.launch {
            try {
                saveMachineSwitchData(romContext, folder, controller, check)
                finishSwitch(proceed = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                switchNotice = "保存未完成，已保留当前机型。${error.localizedMessage.orEmpty()}"
            } finally {
                switchBusy = false
            }
        }
    }

    val romPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        switchScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val input = romContext.contentResolver.openInputStream(uri) ?: error("无法打开 ROM")
                    input.use { it.readBytes() }
                }
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "custom.rom"
                requestSwitch { controller.loadCartridge(bytes, name) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                switchNotice = "读取 ROM 失败：${error.localizedMessage.orEmpty()}"
            }
        }
    }

    switchCheck?.let { check ->
        AlertDialog(
            onDismissRequest = { if (!switchBusy) finishSwitch(proceed = false) },
            title = { Text("切换机型前保存") },
            text = {
                val items = buildList {
                    check.disks.forEach { add("${('A' + it.index)} 驱软盘有未保存的修改") }
                    if (check.printOutput) add("打印机有输出")
                    if (check.recording) add("磁带机有未保存的录音")
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(items.joinToString("\n"))
                    Text(if (switchBusy) "正在保存…" else "切换后将清空软盘、磁带和打印记录。")
                    if (switchNotice.isNotEmpty()) Text(switchNotice)
                }
            },
            confirmButton = {
                TextButton(enabled = !switchBusy, onClick = {
                    switchNotice = ""
                    switchBusy = true
                    try {
                        saveSwitchFolder.launch(null)
                    } catch (_: Exception) {
                        switchNotice = "无法打开系统文件夹选择器。"
                        switchBusy = false
                    }
                }) { Text("保存并切换") }
            },
            dismissButton = {
                Row {
                    TextButton(enabled = !switchBusy, onClick = { finishSwitch(proceed = false) }) { Text("取消") }
                    TextButton(enabled = !switchBusy, onClick = { finishSwitch(proceed = true) }) { Text("不保存并切换") }
                }
            },
        )
    }
    if (switchCheck == null && switchNotice.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { switchNotice = "" },
            text = { Text(switchNotice) },
            confirmButton = { TextButton(onClick = { switchNotice = "" }) { Text("知道了") } },
        )
    }

    // ROM 来源变化时刷新界面：controller 里的字段是 @Volatile，Compose 感知不到，
    // 靠这里低频轮询把值搬进 State 才会触发重组。
    var peripheralRevision by remember { mutableLongStateOf(controller.machineRevision) }
    var romName by remember { mutableStateOf("") }
    var romFromLocal by remember { mutableStateOf(false) }
    /* 合并轮询：ROM 名与核心错误读的都是控制器里同量级的几个字段，
     * 拆成两个 300ms/200ms 协程没有意义 —— 多一个协程就多一份调度开销，
     * 而且 Compose 侧每个 State 写入都要过一次快照系统。
     * 合并且加「值变才写」保护：给 State 赋相同值虽不必然重组，
     * 但仍会走一遍快照写入 + 读取失效检查，白白消耗。
     */
    LaunchedEffect(controller) {
        while (true) {
            peripheralRevision = controller.machineRevision
            val n = controller.currentRomName
            if (n != romName) romName = n
            val local = controller.currentFromLocal
            if (local != romFromLocal) romFromLocal = local
            /* 红字只放「核心真故障」。按 Web 版语义，这等价于状态机进入 error 态，
               即机器起不来（ROM 载入失败、缓冲分配失败、抛异常）。
               存档被拒这类操作反馈不在这里 —— 它们走 toast。 */
            val e = controller.coreError
            if (e != error) error = e
            delay(300L)
        }
    }
    /* 按 Web 版拆成两个开关。
     *
     * Web 版是**两层**开关，职责完全不同：
     *   showVirtualKeyboard  —— 顶栏 ⌨ 控制。决定「虚拟键盘栏」整块是否存在，
     *                           连带功能键栏一起显隐（App.tsx:1476
     *                           `showVirtualKeyboard && running`）。
     *   imeOpen              —— 功能键栏**最右边**那颗键控制
     *                           （App.tsx:1535 `setImeOpen((v) => !v)`）。
     *                           只切换系统输入法本身，功能键栏**留着不动**。
     *
     * 安卓这边不能只有 keyboardOn 一个开关：右端按钮若走 onHideKeyboard →
     * keyboardOn = false，既收起系统键盘、又把整排功能键栏一起干掉，
     * 就跟顶栏那个开关变成同一件事了。
     *
     * 两个开关：
     *   keyboardOn —— 总开关（顶栏）。控制功能键栏是否出现。
     *   imeOn      —— 系统输入法开关（功能键栏右端）。只控制 IME 显隐。
     *
     * 联动规则（照 Web 版行为）：
     *   · 打开总开关 → imeOn 跟随打开（Web 版 VirtualKeyboard 挂载即聚焦唤出输入法）
     *   · 关闭总开关 → 两者一起关。
     *   · 功能键栏里点任意功能键 → 收起 IME（Web 版 App.tsx:1510 setImeOpen(false)），
     *     因为那些键正是「系统键盘挡着按不到」才做的，用完就该让它让位。
     */
    LaunchedEffect(keyboardOn, imeOn, imeTick) {
        if (keyboardOn && imeOn) {
            /* 请求焦点要等一会儿：输入法刚弹出的瞬间抢焦点常失败，
               SurfaceView 刚布局完时焦点也可能被系统重置。 */
            delay(80L)
            runCatching { focusRequester.requestFocus() }
            delay(60L)
            /* ⚠️ 不要换成 withFrameNanos 等帧：窗口画面静止时没有新帧要绘制，
               这个挂起永远不返回，后面的 show 就不会执行。
               也不要依赖 WindowInsets.isImeVisible：本窗口 adjustNothing 读不到。 */
            showIme(keyboard, romContext, composeView)
            delay(200L)
            if (keyboardOn && imeOn) showIme(keyboard, romContext, composeView)
        } else {
            keyboard?.hide()
            /* 总开关关掉（或 imeOn 关）时，隐藏输入框**必须失去焦点** ——
               等价 Web 版 VirtualKeyboard 里 enabled=false 的 `el.blur()`。
               不清焦点的话：输入框仍以输入法焦点视图的身份挂在那里，
               实体键盘按键一进 dispatchKeyEvent 就被当成「输入法焦点」放行给系统，
               系统随即弹出虚拟键盘 —— 也就是「触摸+实体键鼠并存、顶栏键盘钮关着，
               用实体键盘打字却弹出虚拟键盘」的根因。
               焦点走了之后 onFocusChanged 会回报告 keyboardInputFocused=false，
               实体键盘按键改走直接映射发送这条路径（蓝牙/车机键盘照常可用）。 */
            if (!keyboardOn || !imeOn) runCatching { focusManager.clearFocus() }
        }
    }

        // 存档/读档、画面色彩与外设面板的状态（顶栏、画面区与面板共用）。
        var surfaceView by remember { mutableStateOf<EmulatorSurfaceView?>(null) }

        // 全屏自动捕获，窗口模式点击画面捕获。关于弹窗显示期间释放鼠标。
        val activity = romContext as? MainActivity ?: composeView.context as? MainActivity
        LaunchedEffect(fullscreenOn, showAbout) {
            activity?.setImmersiveFullscreen(fullscreenOn)
            activity?.setFullscreenActive(fullscreenOn)
            activity?.configureCapture(fullscreenOn, showAbout)
        }
        /* 长按 Esc 退出全屏（Activity 层计时后回调到这里）。 */
        DisposableEffect(activity) {
            activity?.onLongPressEscape = { fullscreenOn = false }
            onDispose { activity?.onLongPressEscape = null }
        }
        /* 关于弹窗打开时抓一帧画面做模糊背景（依赖 surfaceView 已声明，所以放这里）。
         *
         * 必须在 IO 线程调 captureSurfaceBitmap —— 它内部 latch.await(500ms) 阻塞
         * 等 PixelCopy 回调，而回调 post 到**主线程** Handler。
         * LaunchedEffect 默认跑在主线程：若在那里阻塞，主线程被占住 → 回调排不进来
         * → 必然超时 → aboutShot 永远为 null。 */
        LaunchedEffect(showAbout) {
            if (!showAbout) {
                aboutShot = null
                return@LaunchedEffect
            }
            /* 关于框打开期间**持续刷新**模糊底图 —— 画面还要继续动，只拍一帧是定帧。
               每 ~33ms 重抓一帧（30fps），复用同一块 Bitmap；每次 asImageBitmap()
               产新 wrapper 赋给 aboutShot → Compose 重绘 Image(blur 12dp) → 画面在动。 */
            withContext(Dispatchers.IO) {
                var buf: android.graphics.Bitmap? = null
                while (true) {
                    val v = surfaceView
                    if (v != null) {
                        val shot = captureSurfaceBitmapInto(v, buf)
                        if (shot != null) {
                            buf = shot.first
                            val image = shot.second
                            withContext(Dispatchers.Main.immediate) {
                                if (showAbout) aboutShot = image
                            }
                        }
                    }
                    delay(33)
                }
                /* 不在这里 recycle buf：aboutShot 可能还引用着它（Compose 正在画上一帧），
                   回收会崩。协程取消时 buf 失去引用，交给 GC。 */
            }
        }
        var colorMode by remember { mutableStateOf(0) }
        var stateNote by remember { mutableStateOf("") }
        /* toast 文案与显隐：stateNote 变化 → 显示 5 秒 → 自动隐藏（照 Web 版 5000ms）。 */
        var toastMsg by remember { mutableStateOf("") }
        /* toast 的定位锚点（贴在面板标签栏下面）：
           · panelTopY —— 控制面板整体顶部在根坐标系里的 y（px）
           · tabBarH   —— 面板一级标签栏自身高度（px），由 ControlPanelHost 上报
           两者相加 = 标签栏下沿，toast 就贴在这条线上。 */
        var tabBarH by remember { mutableStateOf(0f) }
        /* 操作反馈 → toast。Web 版 showNotice(msg,level) 走 5000ms 自动消失，
           跟顶栏状态灯无关 —— 存档被拒、插盘失败这类都属于操作反馈。 */
        LaunchedEffect(stateNote) {
            if (stateNote.isEmpty()) return@LaunchedEffect
            toastMsg = stateNote
            delay(5000L)
            toastMsg = ""
        }
        /* 打开 app 默认选中机型板块：默认停在 render 的话，一进 app 机器是空的
         * （机型/卡带那条显示「请选择机型或卡带」）而面板却停在色彩设置上。
         * 机型是所有操作的前提 —— 没装卡什么都跑不了，所以默认停在机型。 */
        var peripheralTab by remember { mutableStateOf("machine") }
        // 扫描线开关（渲染面板）。
        var scanlines by remember { mutableStateOf(false) }
        // 3D 电视模式（渲染面板）。true = GLES2 完整 pass 链渲染，
        // false = 2D 平面贴图。默认关。
        var use3d by remember { mutableStateOf(false) }
        // 功能键栏的修饰键按住状态（Ctrl / Alt 是开关式，不是瞬时按键）。
        var heldModifiers by remember { mutableStateOf(setOf<String>()) }
        // 帧率读数：每秒从控制器取一次，不做每帧重组。
        var fpsReadout by remember { mutableStateOf(0f) }
    /* 顶栏灯色要的三个状态，全部走轮询同步进来（controller 里是 @Volatile 字段，
       Compose 观察不到）。 */
    var runningUi by remember { mutableStateOf(controller.isRunning) }
    var pausedUi by remember { mutableStateOf(controller.isPaused) }
    /* 学习机标志（顶栏「学习机」徽标）。
       依据是核心 `keyboardIsMachineInput()`（见 controller.isLearningMachine 注释），
       换 ROM 后必须重新问，所以跟灯色一起走同一处轮询同步成 State。 */
    var learnUi by remember { mutableStateOf(controller.isLearningMachine) }
    /* 已载入机器（≠ 在跑）：顶栏灯要区分「关机（琥珀）」和「待机（暗底座）」。 */
    var hasMachineUi by remember { mutableStateOf(controller.hasMachine) }

        /* 机器通电状态 + 屏幕内腔矩形 + Surface 尺寸。
         *
         * 「已关机」提示（照 Web 版 EmulatorCanvas.tsx:1241）只在断电时出现，
         * 而且要精确盖在**屏幕内腔**上 —— 3D 模式下外框画在外壳网格上，
         * 盖满整个画面会把外框一起糊黑；关机后外框必须一直看得见。
         *
         * 内腔矩形由 TvRenderer.getScreenRect() 逐顶点投影算出（归一化 0~1），
         * 这里再乘上容器像素尺寸换成 Compose 的 dp。3D 关着时没有渲染器，
         * 退化成铺满（2D 模式画面本来就铺满容器）。
         *
         * 轮询而不是回调：渲染和断电都发生在渲染线程，且断电那一刻内腔矩形
         * 不会变（网格固定），100ms 一次足够，也避免跨线程改 Compose 状态。
         */
        var poweredUi by remember { mutableStateOf(false) }
        var screenBox by remember { mutableStateOf<FloatArray?>(null) }
        /* Surface 真实像素尺寸：screenBox 是按它算出来的，换算显示尺寸时要用同一个数。 */
        var surfaceSize by remember { mutableStateOf(IntSize.Zero) }

        // Modem 面板状态：轮询协议桥（状态文字 + 指示灯信号 + 电源）。
        // 100ms 一次即可 —— 指示灯是「刚发过/刚收过」的短时点亮，太快没必要。
        var modemUi by remember { mutableStateOf(ModemUiState()) }
        /* 每 100ms（每秒 10 次）无条件 modemUi = modemUi.copy(...) 且每次新建
         * `{ on -> controller.modem?.power(on) }` lambda 是浪费。
         *
         * 危害是双重的：
         *   ① ModemUiState 的 onTogglePower 是函数字段，新 lambda 与旧 lambda
         *      引用不同 → data class 的 equals 恒为 false →
         *      即使状态一个字都没变，Compose 也判定「变了」。
         *   ② 这个 State 在页面顶层，一变就让整个 Composable 重组 ——
         *      顶栏、AndroidView 画面、底栏、控制面板全跟着重走一遍。
         *      于是每秒被强行重组 10 次，画面和声音自然发涩。
         *
         * 现在：
         *   · 回调移出 State（UI 侧直接拿 controller 调），消除引用不等
         *   · 只在**值真的变了**时才写 State（copy 后与旧值比一次）
         *   · 轮询降到 200ms —— modem 的 tx/rx 指示灯本来就是给人看的，
         *     5Hz 完全够，10Hz 是浪费
         */
        LaunchedEffect(controller) {
            while (true) {
                val m = controller.modem
                val now = System.currentTimeMillis()
                val next = ModemUiState(
                    powered = m != null && m.powered,
                    status = m?.statusText ?: "调制解调器电源已关闭",
                    dialing = m?.dialing == true,
                    carrier = m?.carrier == true,
                    tx = m != null && now < m.txUntil,
                    rx = m != null && now < m.rxUntil,
                )
                if (next != modemUi) modemUi = next
                delay(200L)
            }
        }

        /* 通电状态 + 内腔矩形轮询。
         *
         * 只在断电时才需要矩形（提示层只在断电显示），通电时清空省掉换算。
         * surfacePx 由 AndroidView 的 onSizeChanged 写入，保证是 Surface 真实像素；
         * getScreenRect 内部用的是与 buildMvp 同一个 viewport，两边同源才对得上。
         */
        LaunchedEffect(controller, surfaceView, use3d) {
            while (true) {
                val on = controller.isPoweredOn
                /* 所有 State 写入都加「值变才写」：这几个都是低频变化的状态
                 * （通电/运行/暂停/载入），但循环是 100ms 一轮 —— 每轮无条件赋值
                 * 会让 Compose 每次走一遍快照写入 + 依赖失效检查，白烧 CPU
                 * （每秒 10 轮 × 5 个 State）。 */
                if (poweredUi != on) poweredUi = on
                /* 顶栏灯色同步（同一处轮询，不额外起协程）：
                   在跑 → 绿；已载入未通电 → 琥珀就绪；
                   通电但暂停 → 暗绿；什么都没载入 → 暗。 */
                val running = controller.isRunning
                if (runningUi != running) runningUi = running
                val paused = controller.isPaused
                if (pausedUi != paused) pausedUi = paused
                val hasMach = controller.hasMachine
                if (hasMachineUi != hasMach) hasMachineUi = hasMach
                /* 学习机标志同步：核心判定（keyboardIsMachineInput），换机型后自动跟着变。 */
                val learn = controller.isLearningMachine
                if (learnUi != learn) learnUi = learn
                if (on) {
                    screenBox = null
                } else {
                    val view = surfaceView
                    /* 用 View 自报的 Surface 像素而非 Compose 的 surfacePx：
                       两者理论上相同，但 letterbox / 重建后的真实值只有 View 知道，
                       混用会导致提示层与画面错位。 */
                    val px = view?.surfaceSizePx()
                    val rect = if (use3d) view?.screenRect() else null
                    /* 3D：按 getScreenRect 归一化矩形换算成 Surface 像素；
                       2D：画面铺满（Web 版 2D 的 screenRect 就是 {0,0,1,1}）。 */
                    /* 只存**归一化**矩形（0~1）和 Surface 像素尺寸，不在这里换算成
                       容器 dp —— 容器的真实尺寸只有 Compose 测量后才知道，
                       提前换算等于拿旧值算新布局，必偏。 */
                    val wPx = px?.get(0) ?: 0
                    val hPx = px?.get(1) ?: 0
                    if (wPx > 0 && hPx > 0 && (surfaceSize.width != wPx || surfaceSize.height != hPx)) {
                        surfaceSize = IntSize(wPx, hPx)
                    }
                    screenBox = when {
                        wPx > 0 && hPx > 0 -> rect ?: floatArrayOf(0f, 0f, 1f, 1f)
                        else -> null
                    }
                }
                delay(100L)
            }
        }

        /**
         * 整体布局：顶栏 / 画面 / 功能键栏 / 底栏，纵向四段。
         *
         * 参照 Web 版移动端（.topbar + .stage + .bottom-stack + .bottombar）：
         *   · 顶栏常驻，只放品牌/状态/帧率/键盘开关，信息最少化
         *   · 画面用 weight(1f) 吃掉所有剩余高度 —— 诊断文字和提示若挂在顶部
         *     逐行往下推，会把画面挤成一条
         *   · 功能键栏只在键盘打开时出现（Esc/Tab/Ctrl 输入法根本不发）
         *   · 底栏常驻一排栏目入口，所有面板从这里弹出
         */
        /* 整页背板：Web 版 .app 是「点阵 + 斜向渐变」两层背景（app.css:203）：
             background-color: #2e343c;
             radial-gradient(#1b2127 1.1px, transparent 1.2px)  ← 小孔点阵
             linear-gradient(145deg, #343c44 0%, #2e353d 44%, #292f38 100%)
             background-size: 5px 5px
           整个软件底图是很多小孔的背板，这里照搬：
           底色 #2e343c 打底、上面画 5dp 网格的小孔，再叠 145deg 斜向渐变。
           点阵用 drawBehind 逐点画 —— 5dp 格子在 1080p 屏约 13px，
           一屏约 100×200 = 2 万个小孔，Canvas 一次 drawCircle 循环代价可接受，
           且只在尺寸变化时重画（drawBehind 跟随布局，不是每帧）。 */
        /* toast 要叠在画面上方（Web 版 .toast 是 position:absolute），
           Column 的子项只会顺排、做不到叠放，所以外面包一层 Box：
           Column 铺满，toast 用 Box 的 TopCenter 对齐压在顶部。 */
        /* 画面内容：全屏模式下要单独铺满整屏，所以抽成变量可复用。 */
        val screenContent: @Composable () -> Unit = {
            Box(modifier = Modifier.fillMaxSize().clipToBounds().background(MachineSkin.ScreenBezel)) {
                val emu = controller
                AndroidView(
                    factory = { context ->
                        EmulatorSurfaceView(context).apply {
                            this.controller = emu
                            this.use3d = use3d
                            this.colorMode = colorMode
                            this.scanlines = scanlines
                            surfaceView = this
                            activity?.attachCaptureSurface(this)
                        }
                    },
                    // update 块：Compose 状态变化时重新应用到 view 上。
                    // 之前只靠面板回调里的 surfaceView?.use3d = it 赋值，
                    // 一旦 surfaceView 引用没拿到（factory 未执行/被回收），
                    // 开关就变成「只改了 Compose 状态、view 毫无反应」。
                    update = { view ->
                        if (view.use3d != use3d) view.use3d = use3d
                        /* 3D 面板控件动作（照 Web 版 handlePanelControl，App.tsx:809）：
                           电源键 —— 运行中则关机，否则开机。
                           音量旋钮暂未接（安卓侧还没有音量状态，接之前不假装能调）。 */
                        view.onPanelControl = { id ->
                            if (id == "power") {
                                val emuNow = controller
                                if (emuNow != null) {
                                    if (emuNow.isPoweredOn) emuNow.powerOff() else emuNow.powerOn()
                                }
                            }
                        }
                        surfaceView = view
                    },
                    modifier = Modifier.fillMaxSize(),
                )

                /* —— SurfaceView 的 Surface 是独立合成层，Modifier.blur 画不到它上面。
                   做法：showAbout 时贴一张 PixelCopy 截图（aboutShot）并加 blur，
                   视觉上等价于「画面被冻住并糊了」。
                   放在 AndroidView 之后 = 在画面之上，但只盖画面区域（fillMaxSize
                   在 screenContent 的 Box 内，即画面框）。 */
                if (showAbout && aboutShot != null) {
                    androidx.compose.foundation.Image(
                        bitmap = aboutShot!!,
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.FillBounds,
                        modifier = Modifier
                            .fillMaxSize()
                            .blur(12.dp),
                    )
                }

                /* ---- 「已关机」提示（照 Web 版 EmulatorCanvas.tsx:1241）----
                 *
                 * 只在断电时出现，盖在**屏幕内腔**上而不是整个容器 ——
                 * 3D 电视的外框画在外壳网格上，盖满会把外框糊黑，
                 * 而关机后外框必须一直看得见（外壳走环境光）。
                 *
                 * 两个约束：
                 *  1) **不能影响电视机大小** —— BoxWithConstraints 若直接放进画面 Box
                 *     并给固定 size(dp)，Compose 的 Box 会按「最大子项」测尺寸，
                 *     外面 aspectRatio 的约束就被顶歪，电视机整体被缩放。
                 *     外层 Box 用 matchParentSize()（尺寸恒等于容器，不外扩），
                 *     内层内容用 graphicsLayer 的 translationX/Y 定位 ——
                 *     graphicsLayer 只在绘制阶段平移，**完全不参与测量**，撑不动容器。
                 *
                 *  2) **不能偏右下** —— 拿 surfaceSize（上一轮轮询的旧值）去换算 dp
                 *     再和这一帧的 constraints 混算，单位与时序两重错位。
                 *     screenBox 只存归一化矩形（0~1），换算只用**本次测量**的
                 *     constraints.maxWidth/Height —— 与 Surface 像素无关
                 *     （Surface 本来就铺满容器，aspectRatio 已锁网格比例）。
                 *
                 * 三件元素与配色逐项照搬 app.css：
                 *   电源图标 46dp（窄屏 34dp）、色 #4A5568
                 *   「已关机」15sp（窄屏 13sp）、色 #A3ADB7、字距 0.08em
                 *   「请加载镜像并开机」11sp（窄屏 10sp）、色 #586069、字距 0.04em
                 *   纵向间距 10dp（窄屏 7dp），三件元素两处 gap 同值
                 *
                 * 交互：不消费事件 —— 与 Web 版 pointer-events:none 一致。
                 */
                val boxNorm = screenBox
                if (!poweredUi && boxNorm != null) {
                    Box(modifier = Modifier.matchParentSize()) {
                        BoxWithConstraints(modifier = Modifier.matchParentSize()) {
                            val narrow = maxWidth <= 520.dp
                            val cw = constraints.maxWidth.toFloat()
                            val ch = constraints.maxHeight.toFloat()
                            // 内腔中心（容器 px）。归一化矩形直接乘容器尺寸，无中间换算
                            val cx = (boxNorm[0] + boxNorm[2]) / 2f * cw
                            val cy = (boxNorm[1] + boxNorm[3]) / 2f * ch
                            var contentW by remember { mutableStateOf(0f) }
                            var contentH by remember { mutableStateOf(0f) }

                            /* 内容尺寸自适应（图标 + 两行字撑出来的实际大小），
                               用 translation 把它的中心对到内腔中心，而不是给它一个
                               固定 size —— 固定 size 才是不参与布局却仍被测量的祸根。 */
                            Column(
                                modifier = Modifier
                                    .graphicsLayer {
                                        // 内容以自身左上为原点，先画出来再平移：
                                        // 平移量在 layout 阶段是未知的，所以用 onGloballyPositioned
                                        // 拿到自身尺寸后再回填（见下方 state）。
                                        translationX = cx - contentW / 2f
                                        translationY = cy - contentH / 2f
                                    }
                                    .onGloballyPositioned { p ->
                                        contentW = p.size.width.toFloat()
                                        contentH = p.size.height.toFloat()
                                    }
                                    .pointerInput(Unit) { /* 不消费：事件继续传给下面的画面 */ },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                /* 电源符号，逐段照 Web 版 SVG：
                                   viewBox 0 0 24 24，stroke-width 1.6，圆头线帽。
                                     M12 3.5 L12 11        竖线
                                     M7.2 6.4 A7.2 7.2 0 1 0 16.8 6.4
                                  圆弧按 SVG 参数解算：圆心必在 x=12 中垂线上，
                                  到 (7.2,6.4)/(16.8,6.4) 距离均为 7.2 → y=11.7666；
                                  large-arc=1 + sweep=0 → 绕底部的大弧，上方留缺口。
                                  SVG 数学角 -131.81° 起、逆时针 276.38°
                                  → Android drawArc 顺时针坐标：startAngle=131.81、sweep=276.38。 */
                                val iconSz = if (narrow) 34.dp else 46.dp
                                Canvas(modifier = Modifier.size(iconSz)) {
                                    val s = size.minDimension
                                    fun u(v: Float) = v / 24f * s
                                    val sw = u(1.6f)
                                    val ink = Color(0xFF4A5568)
                                    drawLine(
                                        color = ink,
                                        start = Offset(u(12f), u(3.5f)),
                                        end = Offset(u(12f), u(11f)),
                                        strokeWidth = sw,
                                        cap = StrokeCap.Round,
                                    )
                                    /* drawArc 的起始角（电源键图标：缺口朝上）：
                                     * SVG 里那段弧是
                                     * M7.2 6.4 A7.2 7.2 0 1 0 16.8 6.4 ——
                                     * large-arc=1 + sweep=0（逆时针），从左边起笔绕过底部到右边，
                                     * 所以**缺口在正上方**，这是电源键的标准图形。
                                     *
                                     * 口径：缺口必须居中在正上方 270°（Android 的 drawArc
                                     * 是顺时针坐标系，直接按下面的角度算）。缺口宽度 =
                                     * 360 - 276.38 = 83.62°，两侧各 41.81°，
                                     * 所以起点 = 270° + 41.81° = 311.81°，
                                     * 顺时针扫 276.38° 到 588.19°(=228.19°)，
                                     * 缺口恰好是 228.19°→311.81°，正对上方、左右对称。
                                     */
                                    drawArc(
                                        color = ink,
                                        startAngle = 311.81f,
                                        sweepAngle = 276.38f,
                                        useCenter = false,
                                        topLeft = Offset(u(4.8f), u(4.5666f)),
                                        size = Size(u(14.4f), u(14.4f)),
                                        style = Stroke(width = sw, cap = StrokeCap.Round),
                                    )
                                }
                                val gap = if (narrow) 7.dp else 10.dp
                                Spacer(Modifier.height(gap))
                                Text(
                                    text = "已关机",
                                    fontSize = if (narrow) 13.sp else 15.sp,
                                    letterSpacing = 0.08.em,
                                    color = Color(0xFFA3ADB7),
                                )
                                Spacer(Modifier.height(gap))
                                Text(
                                    text = "请加载镜像并开机",
                                    fontSize = if (narrow) 10.sp else 11.sp,
                                    letterSpacing = 0.04.em,
                                    color = Color(0xFF586069),
                                )
                            }
                        }
                    }
                }
            }
        }

        /* 模糊加在主界面这一层（showAbout 为真时），不是加在 Dialog 里：
         * 关于是 Compose `Dialog`，开的是**独立 Window**，窗口里的内容无法模糊窗口外
         * 的主界面；若只在 Dialog 内部加 blur，会把弹窗自己的文字也糊掉。
         * 加在这一层 → 「底下的模拟器画面是糊的、关于窗口是清晰的」
         * —— 等价于 Web 版的 `backdrop-filter: blur(2px)`。
         *
         * 用的是 `Modifier.blur`：API 31+ 走 RenderEffect 真模糊，
         * API 31 以下 Compose 自动回退为不模糊（不做假效果）。
         * 模糊半径取 2dp，与 Web 版 `blur(2px)` 同一档 —— 只要「看得出糊了」，
         * 不追求浓到看不清画面。
         * 必须套在 `graphicsLayer` 生效的层上：`Modifier.blur` 自带 layer。 */
        Box(
            modifier = Modifier
                .fillMaxSize()
                /* Modifier.blur 在这里只糊得到「顶栏/底栏」这类 Compose 自绘内容，
                   画面本身（SurfaceView 独立合成层）糊不到 —— 所以另外在
                   screenContent 里贴 PixelCopy 截图的模糊版。
                   两个一起用：截图失败时至少还有这层的模糊，不能把这里删掉。 */
                .then(
                    if (showAbout) {
                        Modifier.blur(2.dp)
                    } else {
                        Modifier
                    },
                ),
        ) {
            if (fullscreenOn) {
                /* 画面全屏：只留模拟器画面，隐藏顶栏、功能键栏、
                   底栏、外设面板、toast 等一切其他内容；画面按自身比例居中，不溢出屏幕。
                   3D 电视用 TV_GRID_ASPECT，普通机器 4:3。背景纯黑，四周不留机身背板。
                   按系统返回键、长按 Esc 或单击鼠标中键退出。 */
                BoxWithConstraints(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                    val ratio = if (use3d) TV_GRID_ASPECT else 4f / 3f
                    val w = (maxHeight * ratio).coerceAtMost(maxWidth)
                    val h = (w / ratio).coerceAtMost(maxHeight)
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(width = w, height = h),
                    ) {
                        screenContent()
                    }
                }
                androidx.activity.compose.BackHandler(enabled = fullscreenOn) {
                    fullscreenOn = false
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF2E343C))
                        /* 背板小孔点阵必须烘成位图：
                         * drawBehind 的 lambda 在**每一次重绘**都会执行，上层任何 State 变化
                         * （切面板、开下拉、帧率读数每秒更新）都会触发重组 + 重绘 →
                         * 每轮把整屏小孔重画一遍。1080p 上 5dp 一格约 2 万个圆，
                         * 一个 drawCircle 一次独立的 Skia 路径填充，单次重绘几十毫秒。
                         *
                         *   · 渐变很便宜，照旧每次 drawRect（一个 shader 填充）
                         *   · 小孔点阵用 drawWithCache 烘成 ImageBitmap，**只栅格化一次**，
                         *     之后每帧只是 drawImage 贴一张位图（GPU 走纹理，几乎零成本）
                         */
                        .drawWithCache {
                            val holeBitmap = run {
                                val w = size.width.toInt().coerceAtLeast(1)
                                val h = size.height.toInt().coerceAtLeast(1)
                                val bmp = androidx.compose.ui.graphics.ImageBitmap(w, h)
                                val c = androidx.compose.ui.graphics.Canvas(bmp)
                                val p = androidx.compose.ui.graphics.Paint().apply {
                                    color = Color(0xFF1B2127)
                                }
                                val stepPx = 5.dp.toPx()
                                val radiusPx = 1.1.dp.toPx()
                                var y = stepPx / 2f
                                while (y < size.height) {
                                    var x = stepPx / 2f
                                    while (x < size.width) {
                                        c.drawCircle(Offset(x, y), radiusPx, p)
                                        x += stepPx
                                    }
                                    y += stepPx
                                }
                                bmp
                            }
                            onDrawBehind {
                                /* ① 斜向渐变 145deg：左上亮、右下暗，模拟机箱表面的漫反射。 */
                                drawRect(
                                    brush = Brush.linearGradient(
                                        colors = listOf(Color(0xFF343C44), Color(0xFF2E353D), Color(0xFF292F38)),
                                        start = Offset(0f, 0f),
                                        end = Offset(size.width, size.height),
                                    ),
                                )
                                /* ② 小孔点阵：贴烘焙好的位图，不再逐点画。 */
                                drawImage(holeBitmap)
                            }
                        },
                ) {
                    // ---- 顶栏 ----
                    MachineTopBar(
                        /* 必须读 State 而不是 controller.isRunning：那是普通 getter，
                           不是 Compose State —— 关机后控制器内部值变了，但 Compose
                           不知道要重组，顶栏灯色就**不会刷新**。
                           这里读一个随 500ms 轮询同步的 State。 */
                        running = runningUi,
                        paused = pausedUi,
                        /* 通电 + 已载入：顶栏要把「关机」和「待机」分成两种灯色，
                           没有这两个量就只能靠 statusNote 猜，关机就会被当成运行中。 */
                        powered = poweredUi,
                        hasMachine = hasMachineUi,
                        /* 学习机标志（Web 版 App.tsx:887 的 .tag-learn）。 */
                        learningMachine = learnUi,
                        fps = fpsReadout,
                        /* 顶栏状态灯**只读核心状态机** state.status（照 Web 版 App.tsx:908）：
                         *   idle/loading/ready/running/paused/error 六态（STATUS_TEXT）。
                         * 其中 error 只在三处出现（useEmulator.ts:658/671/713）——
                         * ROM 缓冲分配失败、ROM 载入失败、载入过程抛异常，
                         * 全是「这台机器起不来」级别的真故障。
                         *
                         * 而操作反馈（存档被拒、插盘失败、载入磁带失败……）走的是
                         * showNotice(msg,'warn') → **悬浮 toast**（App.tsx:1048），
                         * 5 秒自动消失，跟顶栏灯**完全无关**。
                         *
                         * 所以顶栏只留 error（真故障），stateNote 挪去 toast。 */
                        statusNote = if (error.isNotEmpty()) error else "",
                        statusIsError = error.isNotEmpty(),
                        keyboardOn = keyboardOn,
                        onToggleKeyboard = {
                            /* 顶栏总开关**只管功能键栏出不出现**，不碰系统输入法：
                               打开时只把快捷键盘栏亮出来；系统触摸键盘要等用户点
                               快捷栏最右边那颗 ⌨ 键才唤出（那颗键走 imeOn）。
                               关闭时连 imeOn 一起归零，并把按住中的修饰键全部松开
                               —— 整排键都要消失了，Ctrl 若还停在按下态，
                               后续按键会被当成组合键。 */
                            keyboardOn = !keyboardOn
                            if (!keyboardOn) {
                                imeOn = false
                                heldModifiers.forEach { code -> controller.sendKey(code, false) }
                                heldModifiers = emptySet()
                            }
                        },
                        /* 换成非学习机（FC 卡带）时键盘钮会消失，但 keyboardOn 是
                           Activity 层独立状态，不会自动归零 —— 这里兜住，
                           否则换到游戏后功能键栏还挂在画面上。 */
                        onForceKeyboardOff = {
                            if (keyboardOn) {
                                keyboardOn = false
                                imeOn = false
                                heldModifiers.forEach { code -> controller.sendKey(code, false) }
                                heldModifiers = emptySet()
                            }
                        },
                        padOn = padOn,
                        onTogglePad = { padOn = !padOn },
                        fullscreenOn = fullscreenOn,
                        onToggleFullscreen = { fullscreenOn = !fullscreenOn },
                        onAbout = { showAbout = true },
                        /* 用户点了「知道了」：清掉控制器里的错误，红灯随之熄灭。
                           同时把本地 error 也清空 —— 否则界面自己还留着旧文案。 */
                        onDismissError = {
                            controller.clearError()
                            error = ""
                        },
                    )

                    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
                    EmulatorWorkspace(
                        modifier = Modifier.weight(1f),
                        landscape = landscape,
                        screenAspect = if (use3d) TV_GRID_ASPECT else 4f / 3f,
                        screen = screenContent,
                        inputs = {
                        Column {
                    // ---- 功能键栏：仅键盘打开时出现 ----
                    if (keyboardOn) {
                        Box(modifier = Modifier.padding(top = 6.dp)) {
                            FuncKeyBar(
                                heldModifiers = heldModifiers,
                                /* 点功能键 = 「我现在要用功能键，别让系统键盘挡着」。
                                   照 Web 版 App.tsx:1510 setImeOpen(false)：
                                   先收起系统输入法，**按键栏本身留着不动**。
                                   不这么做的话，用户手动收起系统键盘后隐藏输入框仍是
                                   activeElement，点这里会让系统键盘又弹回来盖住这排键。 */
                                onTap = { code ->
                                    imeOn = false
                                    controller.sendKey(code, true)
                                    controller.simHandler.postDelayed({ controller.sendKey(code, false) }, 90)
                                },
                                onToggleModifier = { code ->
                                    imeOn = false
                                    val nowHeld = code in heldModifiers
                                    // 修饰键是「按住/松开」开关：按下发 down，再点一次发 up。
                                    if (nowHeld) {
                                        controller.sendKey(code, false)
                                        heldModifiers = heldModifiers - code
                                    } else {
                                        controller.sendKey(code, true)
                                        heldModifiers = heldModifiers + code
                                    }
                                },
                                /* 右端那颗键 = 「呼出/折叠手机键盘」，**只管 IME**。
                                   照 Web 版 App.tsx:1535 setImeOpen(v => !v)：
                                   只翻 imeOn，keyboardOn 保持 true ——
                                   功能键栏必须留着，否则用户收起输入法后
                                   Esc/Tab/Ctrl 就一起没了。 */
                                imeOn = imeOn,
                                onToggleIme = {
                                    /* 按**真实**可见性决定收起还是呼出 —— 不能盲翻 imeOn：
                                       用户用返回键收起键盘后 imeOn 仍是 true，第一下会
                                       被当成「收起」（看起来没反应）→ 要点两次。 */
                                    if (imeVisible) {
                                        imeOn = false
                                    } else {
                                        imeOn = true
                                        imeTick++
                                    }
                                },
                            )
                        }
                    }

                    /* ---- 触屏双手柄栏：紧贴画面下方，与 Web 版 .touch-bar 位置一致。
                       放在面板之外，因为它是「输入设备」而不是「面板内容」；
                       收起时整块不渲染，不占高度。 */
                    OnScreenPadBar(controller = controller, visible = padOn)

                        }
                        },
                        panel = {
                    Box(modifier = Modifier.fillMaxSize()) {
                    ControlPanelHost(
                        modifier = Modifier.fillMaxSize(),
                        controller = controller,
                        modemUi = modemUi,
                        /* 回调用 remember 固定住引用：每次重组都新建 lambda 的话，
                         * ControlPanelHost 的参数每次都会变 —— 虽然它不是 State
                         * 不会自己触发重组，但会给 Compose 多一次无效比较。
                         * remember 让它在整个页面生命周期里是同一个对象。 */
                        onToggleModemPower = remember(controller) {
                            { on: Boolean -> controller.modem?.power(on) }
                        },
                        tab = peripheralTab,
                        onTab = { peripheralTab = it },
                        colorMode = colorMode,
                        onColorMode = {
                            colorMode = it
                            surfaceView?.colorMode = it
                        },
                        scanlines = scanlines,
                        onScanlines = {
                            scanlines = it
                            surfaceView?.scanlines = it
                        },
                        use3d = use3d,
                        onUse3d = {
                            use3d = it
                            surfaceView?.use3d = it
                        },
                        stateNote = stateNote,
                        onStateNote = { stateNote = it },
                        /* 标签栏高度回传给 MainActivity：toast 要贴在标签栏下沿（见下方 toast 注释）。 */
                        onTabBarHeight = { tabBarH = it },
                        onBrowseLocalRom = { romPicker.launch(arrayOf("application/octet-stream", "*/*")) },
                        currentRomName = romName,
                        currentRomFromLocal = romFromLocal,
                        onPickMachine = { entry -> requestSwitch { entry.loadInto(controller) } },
                        peripheralRevision = peripheralRevision,
                    )
                    if (toastMsg.isNotEmpty() && tabBarH > 0f) {
                        val top = with(LocalDensity.current) { tabBarH.toDp() }
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = top + 6.dp, start = 12.dp, end = 12.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            ToastBar(message = toastMsg, level = ToastLevel.Warn, onClose = { toastMsg = "" })
                        }
                    }
                    }
                        },
                    )

                    /* ---- 底栏：操作提示文案，横贯整屏最下方（对应 Web 版 .bottombar）。
                       竖屏横屏都显示 —— 横屏时画面在左、面板在右，这一条把整页下方收口，
                       视觉上与顶栏上下呼应。
                       没有「面板」收起/展开按钮：安卓的控制面板常驻，不存在收起状态。 */
                    BottomHintBar(
                        padOn = padOn,
                        learningMachine = learnUi,
                    )
                }
            }
        }

        // ---- 关于弹窗（顶栏「关于」触发）----
        // 放在 Column 之外：Dialog 自己开独立窗口，不参与页面布局。
        if (showAbout) {
            AboutDialog(version = APP_VERSION, onClose = { showAbout = false })
        }

        /* 帧率轮询（每秒一次）：帧计数差值是真实渲染帧率，比理论场频更能反映实机状态。
         *
         * 按**真实耗时**算小数：直接用「一秒内的帧数」当帧率的话读数是整数（50 / 60），
         * 且采样窗口整好一秒、稍有偏差就会跳到 49 或 51。
         * 按两次采样之间的实际毫秒数折算，读数带一位小数，
         * 与 Web 版 useEmulator 的 fps 口径一致。 */
        LaunchedEffect(controller) {
            var lastCount = controller.frameCount
            var lastAt = SystemClock.elapsedRealtime()
            while (true) {
                delay(1000L)
                val now = controller.frameCount
                val nowAt = SystemClock.elapsedRealtime()
                val elapsed = (nowAt - lastAt).coerceAtLeast(1L)
                fpsReadout = (now - lastCount) * 1000f / elapsed
                lastCount = now
                lastAt = nowAt
            }
        }

        // 隐藏输入框：只用来接收软键盘/物理键盘的输入，本身不可见。
        //
        // 必须非受控（用 remember 保存真实文本）：若写成 `value = ""` + onValueChange
        // 里只发键，就是**受控输入** —— 状态永远是空串，框架每次都会把输入框重置，
        // 输入法提交的文本被丢弃，onValueChange 甚至可能不触发。
        var inputBuffer by remember { mutableStateOf("") }
        // 上次收到的输入框文本：用来按**内容**比对出新增的字符。
        // 必须按**内容**比对：输入法在 composing / 自动更正时会提交**替换式**内容
        // （长度不变、内容变了），例如把 "e" 换成 "q"。若按长度判增量，
        // 算出 added 为空 → 一个字符都不发 → 输入停在上一个成功发出的字符上。
        // 做法：剥掉与上次相同的公共前缀和公共后缀，中间那段才是这次新增的。
        var lastText by remember { mutableStateOf("") }
        BasicTextField(
            value = inputBuffer,
            onValueChange = { text ->
                // 新增字符 = 去掉公共前缀/后缀后夹在中间的那段。
                // 覆盖：追加(e→eq)、替换(e→q)、中间插入(ab→axb)、重复(e→e)。
                // 不剥后缀的话，中间插入会把已经发过的字符再发一遍。
                val added = text.newPartAfter(lastText)
                lastText = text
                if (added.isNotEmpty()) {
                    for (ch in added) enqueueCharacter(controller, ch)
                }
                inputBuffer = text
            },
            textStyle = TextStyle(color = Color.Transparent, fontSize = 1.sp),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.None,
                autoCorrect = false,
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Ascii,
                imeAction = androidx.compose.ui.text.input.ImeAction.None,
            ),
            cursorBrush = SolidColor(Color.Transparent),
            modifier = Modifier
                .size(1.dp)
                // alpha 0.01 只是视觉隐藏，仍可聚焦接收输入。
                .alpha(0.01f)
                .focusRequester(focusRequester)
                // 焦点状态必须同步给 Activity：它决定 dispatchKeyEvent 是否放行给输入法。
                .onFocusChanged { state ->
                    onInputFocusChanged(state.isFocused)
                    /* 焦点真正到手时再呼一次输入法（show 早于焦点落地会被系统丢弃）。 */
                    if (state.isFocused && keyboardOn && imeOn) {
                        showIme(keyboard, romContext, composeView)
                    }
                },
        )
}

/**
 * 抓取 SurfaceView 当前一帧到指定 Bitmap（可复用），返回 (复用的 Bitmap, ImageBitmap)。
 *
 * 用于「关于」弹窗的动态模糊背景：
 *   SurfaceView 的 Surface 是独立合成层，Compose 的 Modifier.blur 碰不到它 ——
 *   只能先拍下来再模糊。关于框打开期间**反复**调用本函数刷新同一块 Bitmap，
 *   背景里就能看见画面继续在动；只拍一帧的话就是冻住的定帧。
 *
 * reuse：上一轮的 Bitmap，尺寸相同就直接覆盖它（避免每帧分配 8MB 触发 GC 抖动）；
 *        尺寸变了或为 null 就新建。调用方负责回收它。
 *
 * 用 `PixelCopy`（API 24+）从 Surface 直接拷贝；失败（如 Surface 不可用、
 * 正在重建）返回 null，调用方这次跳过刷新（不崩）。
 * 阻塞等待最多 500ms —— 调用点在 IO 线程，不能在主线程调（回调 post 到主线程，会死锁）。
 */
private fun captureSurfaceBitmapInto(
    view: EmulatorSurfaceView?,
    reuse: android.graphics.Bitmap?,
): Pair<android.graphics.Bitmap, androidx.compose.ui.graphics.ImageBitmap>? {
    if (view == null) return null
    val v = view
    if (android.os.Build.VERSION.SDK_INT < 24) return null
    val w = v.width
    val h = v.height
    if (w <= 0 || h <= 0) return null
    return try {
        val bmp = if (reuse != null && !reuse.isRecycled &&
            reuse.width == w && reuse.height == h
        ) {
            reuse
        } else {
            /* 尺寸变了就新建。
               ⚠️ 不要在这里 recycle 旧的：上一层的 Image(aboutShot) 还引用着同一块
               底层 Bitmap，正在绘制时回收会崩（trying to use a recycled bitmap）。
               交给 GC 就行（尺寸变化是极罕见的情况）。 */
            android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        val ok = java.util.concurrent.atomic.AtomicBoolean(false)
        val listener = object : android.view.PixelCopy.OnPixelCopyFinishedListener {
            override fun onPixelCopyFinished(copyResult: Int) {
                if (copyResult == android.view.PixelCopy.SUCCESS) ok.set(true)
                latch.countDown()
            }
        }
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        /* 优先用 Surface 版：SurfaceView 的 Surface 就是画面本身，
           PixelCopy 直接面向它拷；退回到 View 版（对 SurfaceView 需 View 已 attach）。 */
        val surface = try { (v as? android.view.SurfaceView)?.holder?.surface } catch (_: Throwable) { null }
        if (surface != null && surface.isValid) {
            android.view.PixelCopy.request(surface, bmp, listener, handler)
        } else {
            android.view.PixelCopy.request(v, bmp, listener, handler)
        }
        latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (ok.get()) bmp to bmp.asImageBitmap() else { bmp.recycle(); null }
    } catch (_: Throwable) {
        null
    }
}

/**
 * 软键盘输入的一个字符 → 核心按键码，按下后延迟松开（模拟敲击）。
 *
 * 输入法提交的是文本而不是 KeyEvent，所以要自己按「字符 → e.code 等价键码」转换。
 * 组合输入（拼音未上屏）时输入法会给带下划线的合成串，这里只处理单字符，
 * 合成串里出现多个字符（如选词后一次提交「你好」）就逐字符发。
 */
/**
 * 串行输入队列：**同一时刻只允许一次「按下-松开」在飞**。
 *
 * 必须排队：每个字符都立刻按下、60ms 后松开的话，快速输入时第 2 个字符的
 * 「按下」会赶在第 1 个字符的「松开」之前到达，而键盘矩阵每帧只扫一次 ——
 * 同一个键「按下→按下→松开」，中间那次按下被吞，
 * 结果就是**输入 8 位只发出去 7 位**。
 * 队列里有待处理的字符时，上一个松开完成后才发下一个按下。
 * 60ms 间隔（按下与松开要落在不同帧）保留，但不再彼此重叠。
 */
private val keyQueue = ArrayDeque<Triple<String, Boolean, EmulatorController>>()
private var keyBusy = false

/** `this` 相对 [old] 新增的部分：剥掉公共前缀与公共后缀，中间那段就是新增。 */
private fun String.newPartAfter(old: String): String {
    if (startsWith(old)) return substring(old.length)
    var p = 0
    while (p < old.length && p < length && old[p] == this[p]) p++
    var s = 0
    while (s < old.length - p && s < length - p && old[old.length - 1 - s] == this[length - 1 - s]) s++
    return substring(p, length - s)
}

private fun enqueueCharacter(controller: EmulatorController, ch: Char) {
    val base = shiftedBase(ch)?.toString() ?: codeOfChar(ch) ?: return
    val code = if (base.length == 1) codeOfChar(base[0]) ?: return else base
    enqueueKeyTap(controller, code, needsShift(ch))
}

private fun enqueueKeyTap(controller: EmulatorController, code: String, withShift: Boolean) {
    keyQueue.addLast(Triple(code, withShift, controller))
    drainKeyQueue()
}

private fun drainKeyQueue() {
    if (keyBusy) return
    val next = keyQueue.removeFirstOrNull() ?: return
    keyBusy = true
    val (code, withShift, controller) = next
    if (withShift) {
        controller.sendKey("ShiftLeft", true)
        // BBG 的 Shift 上下档键要求 Shift 与字符键**间隔约 2 帧**（否则 `+`变`=`、`*`变`8`）：
        //
        // 固件每帧只扫一次键盘、再按帧把 Shift 状态写进 $5FED；查表前要读 $5FED 的
        // bit5 决定走大写表还是小写表。若 Shift 与字符键在同一帧内按下，固件扫描时
        // $5FED 里还没有 Shift 位，只能查到小写表。
        // 间隔 0 帧 → 小写表（`=`）；间隔 1 帧起 → 大写表（`+`）。
        // 这里取 40ms（约 2 帧@50Hz）留余量。
        controller.simHandler.postDelayed({
            controller.sendKey(code, true)
            // 键盘矩阵扫描每帧一次：按下与松开必须落在不同帧，否则矩阵里看不到。
            controller.simHandler.postDelayed({
                controller.sendKey(code, false)
                controller.sendKey("ShiftLeft", false)
                keyBusy = false
                drainKeyQueue()
            }, 60)
        }, 40)
    } else {
        controller.sendKey(code, true)
        // 键盘矩阵扫描每帧一次：按下与松开必须落在不同帧，否则矩阵里看不到。
        controller.simHandler.postDelayed({
            controller.sendKey(code, false)
            keyBusy = false
            drainKeyQueue()
        }, 60)
    }
}

/** 字符 → 核心认识的按键码（浏览器 e.code 风格）。 */
private fun codeOfChar(ch: Char): String? = when (ch) {
    in 'a'..'z' -> "Key${ch.uppercaseChar()}"
    in 'A'..'Z' -> "Key$ch"
    in '0'..'9' -> "Digit$ch"
    ' ' -> "Space"
    '\n', '\r' -> "Enter"
    '.' -> "Period"
    ',' -> "Comma"
    '/' -> "Slash"
    '-' -> "Minus"
    '=' -> "Equal"
    ';' -> "Semicolon"
    '\'' -> "Quote"
    '[' -> "BracketLeft"
    ']' -> "BracketRight"
    '\\' -> "Backslash"
    '`' -> "Backquote"
    else -> null
}

/**
 * 这个字符是否需要按住 Shift 才能打出来（键位表里带 Shift 的那批符号）。
 *
 * 裕兴键盘的矩阵只记「哪一行哪一列按下」，不区分大小写——
 * 大写字母和上档符号都要配上 Shift 行（0 行 7 列）才有正确效果。
 */
private fun needsShift(ch: Char): Boolean = when (ch) {
    in 'A'..'Z' -> true
    '!', '@', '#', '$', '%', '^', '&', '*', '(', ')', '_', '+', '{', '}', '|',
    ':', '"', '<', '>', '?', '~' -> true
    else -> false
}

/**
 * 上档符号 → 对应的物理键位（Shift + 该键）。
 *
 * 输入法提交的是最终字符（比如「!」），核心矩阵要的是「Digit1 加 Shift」，
 * 所以这里先还原成物理键，再配 Shift。
 */
private fun shiftedBase(ch: Char): String? = when (ch) {
    '!' -> "1"
    '@' -> "2"
    '#' -> "3"
    '$' -> "4"
    '%' -> "5"
    '^' -> "6"
    '&' -> "7"
    '*' -> "8"
    '(' -> "9"
    ')' -> "0"
    '_' -> "Minus"
    '+' -> "Equal"
    '{' -> "BracketLeft"
    '}' -> "BracketRight"
    '|' -> "Backslash"
    ':' -> "Semicolon"
    '"' -> "Quote"
    '<' -> "Comma"
    '>' -> "Period"
    '?' -> "Slash"
    '~' -> "Backquote"
    else -> null
}

/** Keep the SurfaceView in the same composition when the window rotates. */
@Composable
private fun EmulatorWorkspace(
    modifier: Modifier,
    landscape: Boolean,
    screenAspect: Float,
    screen: @Composable () -> Unit,
    inputs: @Composable () -> Unit,
    panel: @Composable () -> Unit,
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            /* 画面区也是悬浮卡片，与顶栏/面板同一套修饰（见 Web 版）：
             *   · 圆角 8dp（与顶栏/面板同半径）
             *   · floatingCard(radius = 8.dp) —— 双层外投影 + 顶部 1px 内高光 + 底部内影
             *   · skinBorder() —— 1dp 渐变描边（上沿亮、其余三边暗）
             * 四周留白由下面的 Layout 测量控制（screenGap = 8dp，与顶栏左右 8dp 同边距）。
             * clipToBounds 要放在圆角之上（先 clip 再画背景/描边）：
             * SurfaceView 走 AndroidView，会被父容器的 clip 裁成圆角。 */
            Box(
                modifier = Modifier
                    .floatingCard(radius = 8.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .skinBorder(radius = 8.dp),
            ) { screen() }
            Box { inputs() }
            Box { panel() }
        },
    ) { children, bounds ->
        val width = bounds.maxWidth
        val height = bounds.maxHeight
        val inputBar = children[1].measure(Constraints(maxWidth = width, maxHeight = height / 2))
        val availableHeight = height - inputBar.height
        /* 画面浮动容器四周的留白：与顶栏左右 8dp 同一套边距，
           让画面「浮」在点阵背板上，不与屏幕任何一侧贴边。 */
        val screenGap = 8.dp.roundToPx()
        /* 横屏下画面宽度不能锁死在 `width * 0.54f`（屏幕宽 54%）：平板横屏（如 1280×800
         * 这类宽屏）下 54% 宽按 4:3 算出的画面高度只有可用高度的六七成 ——
         * 画面下方留一大条空白，而右边面板还占着 46% 宽度。
         *
         * 所以横屏**由高度反推宽度** ——
         *   1) 画面按宽高比尽量撑满可用高度（`screenHeight = availableHeight`）
         *   2) 宽度 = 高度 × 宽高比，但不允许把面板挤到小于 `panelMinWidth`
         *   3) 剩下的宽度全给面板（面板自己会按宽度自适应，标签条可横向滚动）
         * 竖屏保持原样（竖屏宽度本来就紧张，画面按宽度适配）。
         */
        /* 画面可用尺寸要先减去四周留白（screenGap）：
           横屏时画面列宽 = screenAreaWidth 含左右留白，所以画布可用高 = availableHeight - 2*gap。 */
        val screenAreaWidth = if (landscape) {
            val panelMinWidth = 300.dp.roundToPx()
            // 画面理想宽度（撑满高度）与「面板至少留 panelMinWidth」取小者
            val idealW = ((availableHeight - 2 * screenGap) * screenAspect).roundToInt()
            minOf(idealW + 2 * screenGap, (width - panelMinWidth).coerceAtLeast(0))
        } else width
        val panelMinHeight = if (landscape) 0 else minOf(112.dp.roundToPx(), availableHeight / 2)
        val screenAreaHeight = availableHeight - panelMinHeight
        val screenWidth = if (landscape) {
            screenAreaWidth - 2 * screenGap
        } else {
            minOf(width - 2 * screenGap, ((screenAreaHeight - 2 * screenGap) * screenAspect).roundToInt())
        }
        val screenHeight = minOf(screenAreaHeight - 2 * screenGap, (screenWidth / screenAspect).roundToInt())
        val display = children[0].measure(Constraints.fixed(screenWidth, screenHeight))
        val controls = children[2].measure(
            /* 横屏时面板从 EmulatorWorkspace 顶部（y=0）开始放，顶栏自己的下沿没有留白
             * → 面板标签条直接贴住顶栏。这里给面板顶部留一个 screenGap
             * （8dp，与顶栏左右边距、画面四周留白同一套数值），高度相应减掉，
             * 底部仍然贴齐屏幕底。 */
            if (landscape) Constraints.fixed(width - screenAreaWidth, availableHeight - screenGap)
            else Constraints.fixed(width, availableHeight - screenHeight - 2 * screenGap),
        )
        layout(width, height) {
            /* 画面在画面列内居中，四周各留 screenGap（横屏时上下也留）。 */
            display.placeRelative(
                (screenAreaWidth - screenWidth) / 2,
                if (landscape) (availableHeight - screenHeight) / 2 else screenGap,
            )
            if (landscape) {
                controls.placeRelative(screenAreaWidth, screenGap)
                inputBar.placeRelative(0, availableHeight)
            } else {
                inputBar.placeRelative(0, screenGap + screenHeight)
                controls.placeRelative(0, screenGap + screenHeight + inputBar.height + screenGap)
            }
        }
    }
}
