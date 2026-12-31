package com.ymingbo.ember

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import java.nio.ByteBuffer

/**
 * 模拟器画面：SurfaceView + 独立渲染线程（渲染链路下沉）。
 *
 * 之前的链路是「模拟线程拷帧缓冲 → UI 线程转 Bitmap → Compose 重组上屏」，
 * 每帧要过 UI 线程的轮询与重组。这里改成：
 *   模拟线程跑帧 → 渲染线程直接 lockCanvas 画到 Surface → 系统合成上屏
 * 不经过 Compose，UI 线程只负责外设面板。
 *
 * 触控在这里处理：画面是 256x240 的帧缓冲等比放大，触点换算回帧坐标后
 * 作为鼠标事件交给模拟线程（裕兴鼠标是绝对坐标）。
 */
class EmulatorSurfaceView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : SurfaceView(context, attrs), SurfaceHolder.Callback {

    var controller: EmulatorController? = null

    internal var captureHost: WindowCaptureRoot? = null
    var onRequestExitFullscreen: (() -> Unit)? = null
    private val location = IntArray(2)
    private var hoverPos: Pair<Int, Int>? = null

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        captureHost?.focus(this, hasFocus)
    }

    override fun onDetachedFromWindow() {
        captureHost?.focus(this, false)
        super.onDetachedFromWindow()
    }

    private fun mouseArea(): android.graphics.RectF {
        val r = screenRect() ?: return android.graphics.RectF(activeRect())
        return android.graphics.RectF(r[0] * width, r[1] * height, r[2] * width, r[3] * height)
    }

    internal fun onWindowHover(event: MotionEvent) {
        if (!isShown || event.actionMasked != MotionEvent.ACTION_HOVER_MOVE) return
        val emu = controller ?: return
        getLocationOnScreen(location)
        val x = event.rawX - location[0]
        val y = event.rawY - location[1]
        val area = mouseArea()
        if (!area.contains(x, y)) {
            hoverPos = null
            return
        }
        val fx = ((x - area.left) * 256 / area.width()).toInt().coerceIn(0, 255)
        val fy = ((y - area.top) * 240 / area.height()).toInt().coerceIn(0, 239)
        val prev = hoverPos
        hoverPos = fx to fy
        emu.sendMouse(0, fx, fy, fx - (prev?.first ?: fx), fy - (prev?.second ?: fy), event.buttonState and 3, true)
    }

    internal fun onWindowCapturedPointer(event: MotionEvent): Boolean {
        val emu = controller ?: return false
        hoverPos = null
        val mask = event.buttonState and 3
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val area = mouseArea()
                val sx = 256.0 / (if (area.width() > 0f) area.width() else width.coerceAtLeast(1).toFloat())
                val sy = 240.0 / (if (area.height() > 0f) area.height() else height.coerceAtLeast(1).toFloat())
                val pad = event.isFromSource(android.view.InputDevice.SOURCE_TOUCHPAD)
                val ax = if (pad) MotionEvent.AXIS_RELATIVE_X else MotionEvent.AXIS_X
                val ay = if (pad) MotionEvent.AXIS_RELATIVE_Y else MotionEvent.AXIS_Y
                var x = event.getAxisValue(ax).toDouble()
                var y = event.getAxisValue(ay).toDouble()
                for (i in 0 until event.historySize) {
                    x += event.getHistoricalAxisValue(ax, i)
                    y += event.getHistoricalAxisValue(ay, i)
                }
                emu.sendCapturedMove(x * sx, y * sy, mask)
            }
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP,
            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> emu.sendCapturedMove(0.0, 0.0, mask)
        }
        return true
    }

    /**
     * 渲染模式：false = 2D 平面（lockCanvas 直接贴图），true = 3D 电视（EGL + GLES2）。
     *
     * 3D 模式下画面由 TvRenderer 用完整 pass 链绘制：原始画面先拉伸到 1024x960、
     * 生成扫描线，再贴到 3D 屏幕网格上，叠上外壳与辉光。
     *
     * 切换方式：重建渲染线程。因为两条路径对 Surface 的所有权互斥 ——
     * lockCanvas 与 eglCreateWindowSurface 同时抓一个 Surface 会直接崩。
     */
    @Volatile
    var use3d: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            /* 不在 UI 线程里停线程、join、重启。
             *
             * 原来的做法是 setter 里 rendering=false + old.join(800) + 起新线程，
             * 这有两个致命问题：
             *   1. join(800) 会**阻塞 UI 线程**最多 800ms，界面直接卡住；
             *   2. 旧线程可能正卡在 lockCanvas() 里（Surface 被系统锁着），
             *      800ms 根本退不出来 —— 超时后主线程照常起新线程，
             *      于是**两个线程同时抢一个 Surface**，lockCanvas 与
             *      eglCreateWindowSurface 撞车，必崩。
             *
             * 改成：只把模式写进 volatile 标志，渲染线程**自己**在帧循环顶部
             * 检测到模式变了就主动退出，退出前释放自己的 GL 资源，
             * 然后由一个「重建者」在**渲染线程自己**的控制下起新线程。
             * UI 线程只负责改标志，绝不阻塞。
             */
            /* 切到 3D 时，先把 Surface 整个换掉 —— 这是 0x3003 的根治手段。
             * 依据：
             *   · Khronos EGL 规范：EGL_BAD_ALLOC 的正式定义是
             *     "the implementation cannot allocate resources for the new EGL window"
             *     —— 就是"分配不到资源"，与 config 格式匹配无关
             *     （格式不匹配报的是 EGL_BAD_CONFIG / EGL_BAD_MATCH）。
             *   · AOSP 文档关于 Surface 与 Canvas：
             *     "When you lock a Surface for Canvas access, the 'CPU renderer'
             *      connects to the producer"
             *   · StackOverflow 完全同款案例：
             *     "EGL_BAD_ALLOC after switching SurfaceView Surface from Canvas to OpenGL"
             *
             * 串起来就是这样：2D 模式用 holder.lockCanvas() 画画，这一步让
             * **CPU renderer 连上了这个 Surface 的 producer**。之后切 3D，
             * EGL 想在**同一个 Surface** 上再要一份缓冲去画 —— 而 producer
             * 已经被 Canvas 路径占着，驱动分配不出第二份，只能返回 EGL_BAD_ALLOC。
             *
             * 这也解释了为什么各项数据全是"正常"的却绑不上：
             *   surface=1168x993（尺寸对）、fmt=0x1（格式对）、attached=true ——
             *   Surface 本身没毛病，**问题是它已经被 CPU 路径接管过**。
             *
             * 所以调 config 参数（ALPHA、visual id、位深、重试）全都没用，
             * 那些都是"格式协商"层面的事，而这里是"所有权"层面的事。
             *
             * 正确做法：切 3D 前让 Surface 走一次销毁-重建（重建后
             * surfaceCreated 会再次回调），新 Surface 从未被 lockCanvas 碰过，
             * EGL 能干净地拿到它的 producer。
             *
             * 实现上用 requestSurfaceRebuild()：主线程 post 一帧，
             * 等旧渲染线程退出、释放完 Canvas 锁之后再重建。
             */
            /* 切回 2D 也要重建 Surface：旧 Surface 已被 EGL/Canvas 先后占用过，
             * 不换新就一直僵着。切 2D/3D 都走 requestSurfaceRebuild()。 */
            /* 先把新目标模式写下去，再发起重建 —— 重建流程里新起的线程
             * 要读到的是**新值**，否则它会以旧 mode 启动又马上退出。 */
            requestedMode = field
            if (!isInEditMode) {
                requestSurfaceRebuild()
            }

            /* 看门狗：重建若没起线程，400ms×5 次内补起。 */
            scheduleRenderWatchdog("use3d=$field")
        }

    /**
     * 让 SurfaceView 的 Surface 销毁并重建一次。
     *
     * 用途见 use3d setter 里的长注释：2D 的 lockCanvas 会让 CPU renderer
     * 占用 Surface 的 producer，之后 EGL 在同一个 Surface 上分配不到缓冲
     * （EGL_BAD_ALLOC）。换一个全新的 Surface 就能绕开。
     *
     * 做法（全部在主线程）：
     *   1. 旧 Surface 上先做一次空 lockCanvas/unlockCanvasAndPost，
     *      把可能残留的 Canvas 锁彻底释放掉；
     *   2. 对 holder 重新 setFormat —— 这会让系统重建 surface 缓冲，
     *      从而触发 surfaceDestroyed → surfaceCreated → surfaceChanged；
     *      但格式值必须与之前**相同**，否则系统可能不改。所以这里取
     *      当前实际格式原样再设一次。
     *
     * 若这个办法在某些机型上不触发重建，也没关系 —— 后面 init3d 里
     * 还有「一次绑定失败就整体重试」的兜底，不至于退化成不可用。
     */
    private fun requestSurfaceRebuild() {
        /* 必须**不在主线程**等着 join 渲染线程 —— 那会卡住 UI。
         * 所以整个流程放到一个临时后台线程里跑：
         *   等旧线程退出 → 回主线程重建 Surface → 主线程发起新线程。
         */
        // 先置位，把"旧线程自己起接棒线程"这条路堵死（见 renderLoop 尾部）
        rebuilding = true
        Thread({
            val exited = awaitRenderThreadExit(1500)
            rendering = true   // 新 Surface 上要重新跑起来

            postOnMain {
                try {
                    /* 1. 先彻底放掉 Canvas 锁。
                     *
                     * 这是关键：lockCanvas 一次并 unlock 之后，Surface 的
                     * "CPU renderer 连着 producer"这个状态才算干净解除。
                     * 若旧线程退出时正握着一帧没 unlock，系统会一直认为
                     * Canvas 路径占着这个 Surface，EGL 之后照样分配不到缓冲。 */
                    var c: android.graphics.Canvas? = null
                    try {
                        c = holder.lockCanvas()
                    } catch (t: Throwable) {
                        Log.w("EmulatorSurfaceView", "重建前 lockCanvas 失败: ${t.message}")
                    }
                    if (c != null) {
                        c.drawColor(android.graphics.Color.BLACK)
                        runCatching { holder.unlockCanvasAndPost(c) }
                    }

                    /* 2. 让系统真正重建 surface 缓冲。
                     *
                     * SurfaceHolder.setFormat 在新值与旧值相同时直接 return、不触发回调，
                     * 所以必须先设成**另一个**格式再设回目标格式：两次都会实际重建，
                     * 第二次结束就是全新的 Surface。两次调用同帧内完成，中间不会显示。 */
                    /* bounce 不能用 TRANSLUCENT：系统会把它当成 RGB_565 落地
                     * → init3d 按 5/6/5 要 config → 设备没有 565 config → 3D 失败回退 2D。
                     * 所以 bounce/target 都在同深度的 32 位格式间切换（RGBA_8888 ↔ RGBX_8888）：
                     * 值不同保证 setFormat 生效，深度相同不会降到 565。
                     * target 一律回 RGBA_8888 —— 3D 的 EGL config 走 8888，须与 Surface 格式对齐。 */
                    val target = android.graphics.PixelFormat.RGBA_8888
                    val bounce = if (target == android.graphics.PixelFormat.RGBA_8888) {
                        android.graphics.PixelFormat.RGBX_8888
                    } else {
                        android.graphics.PixelFormat.RGBA_8888
                    }
                    val before = changedCount
                    surfaceReady = false
                    runCatching { holder.setFormat(bounce) }
                        .onFailure { Log.w("EmulatorSurfaceView", "重建 setFormat(bounce) 失败: ${it.message}") }
                    runCatching { holder.setFormat(target) }
                        .onFailure { Log.w("EmulatorSurfaceView", "重建 setFormat(target) 失败: ${it.message}") }
                    /* 校验：回调是同步发的，正常情况下这两次 setFormat 之后
                     * changedCount 应已增加。若没变，说明系统忽略了格式变更，
                     * 后面 400ms 的兜底检查会再兜一次，日志里也能看到。 */
                    /* 两次 setFormat 带来两轮 Surface 销毁-创建，第二轮的 surfaceChanged
                     * 到达才算稳定，那之前不起线程；若回调是同步发完的，就地收尾。 */
                    rebuildTargetChanges = before + 2
                    /* 两次 setFormat 若已同步把回调发完，changedCount 已经到位，
                     * surfaceChanged 不会再走 → 这里补一次收尾。 */
                    if (changedCount >= rebuildTargetChanges) {
                        rebuildTargetChanges = 0
                        rebuilding = false
                        startRenderThread()
                    }

                    /* 3. 有些机型 setFormat 不会立刻触发重建回调，
                     * 这时由 surfaceCreated 里的 startRenderThread 起来；
                     * 若没触发，等 400ms 后主动起一次，保证不会"卡死在黑屏"。 */
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        // 兜底期已过：先解除封锁（startRenderThread 在 rebuilding=true 时会拒绝起线程）
                        rebuildTargetChanges = 0
                        rebuilding = false
                        if (renderThread?.isAlive != true && holder.surface?.isValid == true) {
                            startRenderThread()
                        }
                    }, 400)
                } catch (t: Throwable) {
                    Log.w("EmulatorSurfaceView", "Surface 重建请求失败: ${t.message}")
                    /* 异常路径也必须解除 rebuilding：否则 renderLoop 尾部
                     * `if (rebuilding) return` 不许起接棒线程 → 画面永久黑屏。 */
                    rebuilding = false
                    rebuildTargetChanges = 0
                    if (renderThread?.isAlive != true && holder.surface?.isValid == true) {
                        startRenderThread()
                    }
                }
            }
        }, "ember-surface-rebuild").start()
    }

    /**
     * 明确 post 到**主线程**执行，无论当前在哪个线程调用。
     *
     * View.post 在 View 未 attach 时会排队到 attach 之后，在渲染线程里调
     * 语义不够直白；这里直接用主线程 Looper 的 Handler，行为确定。
     */
    private fun postOnMain(block: () -> Unit) {
        val main = android.os.Looper.getMainLooper()
        if (android.os.Looper.myLooper() == main) {
            block()
        } else {
            android.os.Handler(main).post(block)
        }
    }

    /** 渲染线程当前正在跑的模式（与 requestedMode 不同就重建）。 */
    @Volatile
    private var runningMode: Boolean? = null

    /** 上层想要的模式。渲染线程读它决定是否需要重建。 */
    @Volatile
    private var requestedMode: Boolean = false

    /**
     * 看门狗：确保「现在应该有画面」时渲染线程一定活着。
     *
     * 起线程原本只有 surfaceCreated / 400ms 兜底两条路径，没有自愈：
     * 旧线程退出后若 setFormat 没触发 surfaceCreated、或兜底时 surface 还没就绪
     * （isValid=false），就再没人起线程 → 永久黑屏。
     * 这里每隔 400ms×5 次检查：Surface 有效、有渲染意图、线程不在 → 补起；
     * 重试用完静默放弃（避免 Surface 真被销毁时无限空转）。
     */
    private fun scheduleRenderWatchdog(reason: String) {
        val main = android.os.Looper.getMainLooper()
        val handler = android.os.Handler(main)
        /* 重试 5 次 × 每 400ms（共约 2 秒）：旧线程可能还在 lockCanvas 里没退干净，
         * 一次检查太容易落空；而且切 3D 的重建流程本身就要几百毫秒。 */
        for (i in 0 until 5) {
            handler.postDelayed({
                if (renderThread?.isAlive == true) return@postDelayed
                /* 看门狗不得插手正在重建的窗口：那时旧线程已退出、renderThread 为 null，
                 * 补起会和重建流程各起一个 → 两个线程抢同一个 Surface。
                 * 重建期间的线程由 surfaceCreated / 400ms 兜底负责。 */
                if (rebuilding) return@postDelayed
                val surf = holder.surface
                if (surf == null || !surf.isValid) return@postDelayed
                if (requestedMode != use3d) requestedMode = use3d
                rendering = true
                startRenderThread()
            }, 400L * (i + 1))
        }
    }

    /** 起渲染线程（只在 surface 有效时调）。 */
    @Synchronized
    private fun startRenderThread() {
        /* renderThread 只由线程自己退出时清（见 renderLoop 尾部），
           所以这里看到的是可靠值：活着就绝不重复起第二个。 */
        if (renderThread?.isAlive == true) return
        /* 重建期间不许从旁路起线程：surfaceCreated 会先把 rebuilding 置 false
         * 再调本函数，所以挡住的是看门狗/兜底定时器在重建窗口里抢跑。 */
        if (rebuilding) return
        rendering = true
        renderThread = Thread { renderLoop(holder) }.apply {
            name = "ember-render"
            start()
        }
    }

    /**
     * 等旧渲染线程真正退出（最多 [timeoutMs] 毫秒）。
     *
     * 切 3D 时 Surface 要重建，重建前必须先让旧线程放掉 Canvas 锁，
     * 否则新 Surface 虽然干净了，旧线程还抓着**旧** Surface 的 Canvas 不放，
     * 两个线程并存依然会打架。
     *
     * 返回 true = 已退出；false = 超时（此时仍继续重建，靠后面绑定重试兜底）。
     */
    private fun awaitRenderThreadExit(timeoutMs: Long): Boolean {
        val t = renderThread ?: return true
        if (!t.isAlive) return true
        // 通知旧线程退出：帧循环顶部检测到 rendering=false 就会自己收尾
        rendering = false
        return try {
            t.join(timeoutMs)
            !t.isAlive
        } catch (ie: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private var renderThread: Thread? = null
    @Volatile
    private var rendering = false

    /**
     * 正在重建 Surface（切 3D 时用）。
     *
     * 置位期间：旧渲染线程退出后**不许**自行起接棒线程，
     * 一律等重建流程把新 Surface 准备好、由它来起线程。
     * 详见 renderLoop 尾部 stillWanted 处的说明。
     */
    @Volatile
    private var rebuilding = false

    /** 3D 模式专用：EGL 环境与 TV 渲染器（渲染线程独占）。 */
    private var egl: EglCore? = null
    private var tv: TvRenderer? = null
    private var coreTex = 0

    /** 帧缓冲对应的 Bitmap（渲染线程独占复用）。 */
    private var bitmap: Bitmap? = null

    /** surfaceDestroyed 时渲染线程还活着 → 由它自己在退出时回收 bitmap。 */
    @Volatile
    private var recycleBitmapOnExit = false
    private val paint = Paint().apply { isFilterBitmap = false; isAntiAlias = false }

    /**
     * 画面色彩：0 彩色 / 1 绿屏 / 2 黑白（与 Web 版 displayEffects.ts 同算法）。
     * 亮度权重 0.299/0.587/0.114，绿屏染色 0.2/1.0/0.25，用 ColorMatrix 直接在绘制时套用。
     */
    var colorMode: Int = 0
        set(value) {
            field = value
            paint.colorFilter = when (value) {
                1 -> ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    0.299f * 0.2f, 0.587f * 0.2f, 0.114f * 0.2f, 0f, 0f,
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0.299f * 0.25f, 0.587f * 0.25f, 0.114f * 0.25f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )))
                2 -> ColorMatrixColorFilter(ColorMatrix(floatArrayOf(
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0.299f, 0.587f, 0.114f, 0f, 0f,
                    0f, 0f, 0f, 1f, 0f,
                )))
                else -> null
            }
            /* 3D 路径也要同步色彩模式：上面那个 ColorMatrix 只管 2D 的软件绘制，
               3D 画面由 TvRenderer 的着色器画，另有一套 u_colorMode uniform。
               这里把值传下去，3D 渲染器在下一帧 draw() 里提交。 */
            tv?.setScreenColorMode(value)
        }
    private val srcRect = Rect(0, 0, 256, 240)

    /** 帧缓冲的 ByteBuffer 包装（复用，避免每帧分配）。 */
    private var wrapped: ByteBuffer = ByteBuffer.wrap(ByteArray(0))
    private var wrappedBacking: ByteArray? = null

    /**
     * 扫描线强度：0 = 关闭（纯净画面），>0 = 每两行压暗一次。
     *
     * 对应 Web 版「渲染模式」里的 scanline 效果。原生版没有 WebGL 着色器，
     * 用一张 1×2 像素的 ALPHA 位图沿画面横向拉伸做 BitmapShader 平铺 ——
     * 第一行透明、第二行半透明黑，逐行叠在画面之上。
     * 这样不需要在 Java 层遍历像素，GPU 平铺完成，几乎零开销。
     */
    @Volatile
    var scanlines: Boolean = false
        set(value) {
            field = value
            scanPaint.shader = if (value) buildScanlineShader() else null
        }

    private val scanPaint = Paint().apply { isAntiAlias = false }

    private fun buildScanlineShader(): android.graphics.BitmapShader {
        // 1×2 的 ALPHA 图：上=全透明，下=40% 不透明黑。
        // REPEAT 沿 Y 平铺，于是每一行像素下面压一条暗线。
        val tile = Bitmap.createBitmap(1, 2, Bitmap.Config.ARGB_8888)
        tile.setPixel(0, 0, android.graphics.Color.TRANSPARENT)
        tile.setPixel(0, 1, 0x66000000)
        return android.graphics.BitmapShader(
            tile,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        )
    }

    /** 画面显示矩形（帧缓冲等比放大的结果），触控换算用。 */
    private val displayRect = Rect()

    /**
     * 上一次触摸的帧坐标（用于算 dx/dy）。
     *
     * 步步高、小霸王的鼠标是**位移式**（核心侧 MouseMotion::take 只读 dx/dy），
     * 所以必须自己维护上一点来算差值；裕兴用绝对坐标，不看这个字段但也不受影响。
     * null = 手指还没落下（或已抬起），此时位移按 0 处理。
     */
    private var lastFramePos: android.graphics.Point? = null

    init {
        /* 不手动 setFormat，按官方做法交给 SurfaceView 自己管。
         * 依据是 AOSP GLSurfaceView 源码（android14-release 分支，
         * frameworks/base/opengl/java/android/opengl/GLSurfaceView.java）的 init()：
         *
         *   // setFormat is done by SurfaceView in SDK 2.3 and newer. Uncomment
         *   // this statement if back-porting to 2.2 or older:
         *   // holder.setFormat(PixelFormat.RGB_565);
         *
         * 也就是说 SDK 2.3 以上由 SurfaceView 自己决定像素格式，应用手动去设属于画蛇添足：
         * 手动设 RGBA_8888 可能把 Surface 的格式钉死成一个和驱动 config 对不上的值
         * （surface fmt=0x1 而 config vid=4，两边不一致）。
         * 既然官方说不用设，那就交给系统 —— 它最清楚这台的合成器要什么格式。
         *
         * 也**不设** setZOrderMediaOverlay：启用它没有任何改善，反而让格式变成 565。
         * 保持 SurfaceView 默认行为最稳。
         */
        holder.addCallback(this)

        /* SurfaceView 的圆角不能只靠 Compose 的 Modifier.clip：Surface 是独立合成层，
         * 父容器裁剪对它不生效（画面会溢出成方角）。所以给 View 自己设圆角 Outline
         * + clipToOutline，让系统合成层按圆角裁剪。
         * 半径与 MainActivity 里 screenContent 外层 Box 的 8dp 一致 —— 两处要同步改。 */
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: android.view.View, outline: android.graphics.Outline) {
                outline.setRoundRect(
                    0, 0, view.width, view.height,
                    RADIUS_DP * view.resources.displayMetrics.density,
                )
            }
        }
        clipToOutline = true
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        /* Surface 已创建（可能是首次创建，也可能是 requestSurfaceRebuild 触发的重建）。
         *
         * 这里**不设 format** —— 像素格式交给 SurfaceView 自己管，
         * 依据 AOSP GLSurfaceView 的 "setFormat is done by SurfaceView in SDK 2.3
         * and newer"。手动去设反而可能把格式钉成与驱动 config 不一致的值。
         *
         * 切 3D 时 Surface 会被主动重建一次（见 use3d setter / requestSurfaceRebuild），
         * 重建后本回调会再进一次，startRenderThread 里带 isAlive 判断，
         * 旧线程已退出的话就会起新线程接棒。 */

        // 新建 Surface：缓冲尚未就绪，等 surfaceChanged 再置位
        surfaceReady = false
        requestedMode = use3d
        /* surfaceCreated 不复位 rebuilding。
         *
         * 重建流程连续 setFormat 两次（bounce→target）→ 两轮
         * surfaceDestroyed→surfaceCreated。若第一轮 created 就复位 rebuilding，
         * 第二轮 setFormat 销毁 Surface 时 rendering=false，刚起的线程立刻死掉，
         * 看门狗 400ms 后又补起 —— 变成「初始化成功后线程又死」。
         * 所以重建窗口里一律不起线程、不解除封锁，由重建流程自己在窗口结束时
         * （最后一次 surfaceChanged / 400ms 兜底）统一复位并起一次线程。
         * 非重建期的 surfaceCreated（首次启动、切后台回来）rebuilding 本来就是 false，照常起线程。 */
        if (rebuilding) {
        } else {
            startRenderThread()
        }
    }

    /**
     * Surface 缓冲区「真正就绪」的信号。
     *
     * surfaceCreated 回调只代表 Surface 对象建好了，此时原生层未必已经
     * 把图形缓冲区（ANativeWindowBuffer）挂到窗口上 —— 这段时间里
     * eglCreateWindowSurface 仍会报 EGL_BAD_ALLOC(0x3003)。
     * surfaceChanged 才是「缓冲已分配、尺寸已确定」的可靠时机。
     *
     * 渲染线程在 init3d 里先等这个信号（最多等 300ms），等到了再绑，
     * 比盲目 Thread.sleep 靠谱 —— 快的话立刻就走，慢的话也不会白等。
     */
    @Volatile
    private var surfaceReady = false

    /** surfaceChanged 回调计数（诊断用：判断回调到底有没有来过）。 */
    private var changedCount = 0

    /** 重建窗口收尾点：changedCount 达到这个值才算 Surface 稳定（见 surfaceChanged）。
     *  0 表示不在重建窗口内。 */
    @Volatile
    private var rebuildTargetChanges = 0

    /** Surface 实际的像素格式（由 surfaceChanged 回调报告，诊断用）。 */
    @Volatile
    private var actualFormat = 0

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        actualFormat = format
        /* 重建窗口收尾：等两次 setFormat 的回调都走完才解除封锁并起线程。 */
        if (rebuilding && rebuildTargetChanges > 0 && changedCount >= rebuildTargetChanges) {
            rebuildTargetChanges = 0
            rebuilding = false
            startRenderThread()
        }
        // 缓冲就绪信号，先于一切处理 —— 让等着的渲染线程尽快往下走
        surfaceReady = true

        // 画面宽度优先铺满（cover 的横向版本）：宽度 = 视图宽度，高度按 4:3 反推；
        // 若反推高度超过视图高度，就以视图高度为准 —— 任何情况下都不越界、左右不空边。
        val aspect = 256f / 240f
        val w = width
        var h = (w / aspect).toInt()
        if (h > height) {
            // 高度不够：以高度为准反推宽度（仍然铺满，宁可纵向裁掉一点）。
            h = height
        }
        // 横向绝对撑满（left=0, 右边到 width），垂直居中。
        // 垂直居中的原因：水平已经铺满，纵向多出的空间平均分到上下最匀称；
        // 若强行贴顶，底部空一块反而更突兀。
        val top = (height - h) / 2
        displayRect.set(0, top, w, top + h)

        /* 3D 模式的矩形必须是**整个视图**，不是上面这个 4:3 内接框。
         *
         * 原因：3D 路径里画面不是「一张 4:3 图贴进视图」，而是由 TvRenderer
         * 按视图宽高比做透视投影 —— 电视外壳本身就不一定是 4:3，
         * 强行塞进 4:3 框里会被压扁。所以 3D 模式下 EGL surface 就是整个视图，
         * 而触摸坐标换算也必须跟着用整个视图，否则点左边会落到别处。
         *
         * 两条路径各自的「画面矩形」不同，统一由 displayRect3d 区分。
         */
        surfaceW = width
        surfaceH = height
        // 3D 渲染器按 surface 实际尺寸重建投影（只有 3D 模式下 tv 非空）
        if (runningMode == true) {
            tv?.resize(width, height)
        }
        /* 缓冲真正就绪这一刻是起线程的最佳时机：surfaceCreated 里可能
         * 太早（isValid 为 true 但尺寸为 0）导致 init3d 直接失败。
         * 这里补一次看门狗，线程不在就起一个。 */
        scheduleRenderWatchdog("surfaceChanged ${width}x$height")
    }

    /** EGL surface 的实际尺寸（3D 模式下的绘制范围 = 整个视图）。 */
    @Volatile
    private var surfaceW = 0
    @Volatile
    private var surfaceH = 0

    /** Surface 真实像素尺寸，供「已关机」提示层把归一化矩形换算成像素。 */
    /* 复用同一个数组、原地改值：调用方 100ms 轮询一次，每次新建会白产短命数组。
     * 调用方只读不存引用，安全。 */
    private val sizePxScratch = IntArray(2)
    fun surfaceSizePx(): IntArray {
        sizePxScratch[0] = surfaceW
        sizePxScratch[1] = surfaceH
        return sizePxScratch
    }

    /**
     * 电视屏幕内腔的归一化矩形 [x0,y0,x1,y1]（0~1，左上原点），供「已关机」提示定位。
     *
     * 照 Web 版 EmulatorCanvas.tsx:1163 —— 覆盖层只能盖住**屏幕内腔**，
     * 不能盖整个画布：3D 模式的电视机外框画在外壳网格上，盖满会把外框一起糊黑，
     * 而关机后外框必须一直看得见。
     *
     * 2D 模式（或渲染器未就绪）返回 null，调用方退化成铺满容器 ——
     * 2D 下画面本来就铺满，与 Web 版 screenRect={0,0,1,1} 等价。
     *
     * 跨线程读的安全性：getScreenRect 只做纯计算（读 cpuVerts 数组），
     * 无 GL 调用、不碰会被并发改写的状态，所以不加锁。
     */
    fun screenRect(): FloatArray? =
        if (runningMode == true && !use3dFallback) tv?.getScreenRect() else null

    /** 当前模式下触摸坐标换算用的画面矩形。 */
    private fun activeRect(): Rect =
        if (runningMode == true && !use3dFallback) Rect(0, 0, surfaceW, surfaceH) else displayRect

    /** 关机时把画面刷黑（模拟真实电视断电后的黑屏）。 */
    private fun paintBlack(holder: SurfaceHolder) {
        val rect = if (displayRect.isEmpty) null else displayRect
        var canvas: Canvas? = null
        try {
            canvas = holder.lockCanvas()
            if (rect != null) {
                canvas.drawRect(
                    rect.left.toFloat(), rect.top.toFloat(),
                    rect.right.toFloat(), rect.bottom.toFloat(),
                    blackPaint,
                )
            } else {
                canvas.drawColor(android.graphics.Color.BLACK)
            }
        } catch (_: Exception) {
            // Surface 不可用时忽略。
        } finally {
            if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
        }
    }

    /** 黑屏用的纯色画笔。 */
    private val blackPaint = android.graphics.Paint().apply {
        color = android.graphics.Color.BLACK
        style = android.graphics.Paint.Style.FILL
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        /* 不在主线程 join(500) 之后立刻 recycle：join 超时后旧渲染线程可能仍在
         * drawBitmap，recycle 会抛 `trying to use a recycled bitmap` 或写入已释放内存，
         * 而且 join 本身会卡 UI。
         * 改为所有权交接：bitmap 本来就只归渲染线程使用，回收也交给它，退出循环时自己收尾。
         * 主线程不 join、不碰 bitmap。 */
        rendering = false
        /* 位图回收归渲染线程之后，还须把三件事绑到线程生命周期上，否则留下并发窗口：
         *   1. 这里无条件 `renderThread = null` → surfaceCreated 调 startRenderThread
         *      只看 `renderThread?.isAlive`（看到 null）→ 起第二个线程，与还在
         *      release3d() 收尾的旧线程并存；
         *   2. 旧线程退出尾部 `bitmap?.recycle()` 读共享字段，此时新线程可能正拿它
         *      copyPixelsFromBuffer → 花屏/黑屏；
         *   3. 旧线程退出尾部用 `rendering` 判断要不要起接棒线程，而 rendering 已被
         *      新线程置 true → 旧线程再起一个，2~3 个线程抢同一个 Surface。
         * 对应做法：不在主线程清 renderThread（线程退出时自己清）；回收用线程自己捕获的
         * 那份位图、且只在没有别的渲染线程时回收；接棒判断改看 renderThread 字段。
         * 主线程仍不 join、不碰 bitmap。 */
        recycleBitmapOnExit = true
    }

    /** 渲染循环：拿帧缓冲画到 Surface（不经过 UI 线程与 Compose）。 */
    private fun renderLoop(holder: SurfaceHolder) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY)
        /* 本轮模式：读 requestedMode 定下来，写进 runningMode。
         * 之后帧循环里一旦发现 requestedMode != runningMode 就退出本线程，
         * 由 restartAfterModeChange() 起新线程 —— 这样两条路径对 Surface 的
         * 所有权永远只有一个线程持有，不会撞车。 */
        val mode = requestedMode
        runningMode = mode

        // 3D 模式需要 EGL 上下文；失败就退回 2D，绝不让屏幕上什么都没有
        if (mode) {
            if (!init3d(holder)) {
                Log.e("EmulatorSurfaceView", "3D 初始化失败，回退 2D")
                use3dFallback = true
                /* 回退 2D 不需要恢复格式 —— 现在全程不手动 setFormat
                 * （按 AOSP GLSurfaceView 的做法交给 SurfaceView 自己管），
                 * 也就没有"被降成 565 需要改回来"这回事了。 */
            }
        } else {
            use3dFallback = false
        }
        var lastFrame = -1L
        /* 上一帧是否通电。语义要单纯 =「上一帧的通电状态」，不能拿它兼做
           「是否播过动画」的替身：线程重建时机器已断电且动画早播过还好，但断电且
           **没**播过（例如 2D 下断电、之后才切到 3D）会初始化成 true，第一帧就误判成
           「刚断电」、动画多播一遍。直接读控制器真实状态：重建后第一次比较不产生
           跳变，跳变只可能来自之后真实的状态改变。 */
        var lastPowered = controller?.isPoweredOn ?: true
        /* 同样从真实状态起步：固定 true 的话，线程刚起来的前 8 帧会把断电机器
           当成通电，第一帧会多绘一次缓存帧、闪烁一下。 */
        var poweredNow = controller?.isPoweredOn ?: true
        var powerCheckTick = 8    // 首轮立刻刷新，别沿用上面这个初值等 8 帧
        while (rendering) {
            // 模式变了：立刻退出本线程，退出前把资源释放干净（循环尾部 release3d）
            if (requestedMode != mode) {
                break
            }
            val emu = controller
            if (emu == null || (!(mode && !use3dFallback) && displayRect.isEmpty)) {
                Thread.sleep(8)
                continue
            }
            // 断电后核心不再产出新帧，frameCount 冻结，只比 frameCount 会永远停在断电前那一帧。
            // 所以同时盯电源状态：一旦断电就主动刷黑，重新通电再照常绘制。
            // 电源状态每 4ms 不必查一次 JNI：隔几轮查一次就够（断电是用户动作，不会抢在毫秒级）。
            if (++powerCheckTick >= 8) {
                powerCheckTick = 0
                poweredNow = emu.isPoweredOn
            }
            val powered = poweredNow

            /* ---- 3D 面板联动（照 Web 版 EmulatorCanvas.tsx:859-861）----
             * 指示灯跟着通电状态走：开机绿亮、关机暗。
             * 电源键跟着锁存：开机时凹进去、关机时弹出来（与开机关机联动）。
             * 每帧设一次，开销只是几个字段写入。 */
            tv?.apply {
                panelLedOn = powered
                panelPowerLatched = powered
            }

            /* ---- CRT 关机动画（照搬 Web 版 EmulatorCanvas.tsx:882-897）----
             *
             * 要点：动画期间**不取新帧**，用缓存下来的最后一帧反复重绘，
             * 让着色器按动画参数把它压缩、收敛、熄灭。
             *
             * 为什么用最后一帧而不是等新帧：断电后 getFramebuffer() 每次要走一遍
             * 主机侧状态查询，阻塞约 290ms，而动画总共才 470ms；安卓侧虽然不走同样路径，
             * 但断电后核心不再产出新帧，frameCount 冻结，本来就取不到新帧，
             * 所以同样靠缓存帧重绘。
             *
             * 重新开机：立刻取消，否则上一轮余辉会残留在新画面后面。 */
            if (powered) {
                /* 重新开机：清掉「已播过关机动画」，下次断电才会再播。
                 *
                 * 标记不能被每帧无条件清：渲染线程重建（切后台、切 3D/2D、Surface 重建）后
                 * 只要有一帧读到 powered=true（重建瞬间控制器状态未刷新，或新线程读到旧值），
                 * 标记就被抹成 false → 下次检测到断电又 startCrtOff() 播一遍。
                 *
                 * 现在的判据是**真正的关→开跳变**：只有上一帧还是断电、
                 * 这一帧通了电，才算「重新开机」。线程重建后 lastPowered
                 * 已按 crtOffAlreadyPlayed 初始化（见循环入口），
                 * 断电状态下面不会走进这个分支，标记得以保住。 */
                if (!lastPowered) {
                    crtOffAlreadyPlayed = false
                    if (tv != null && tv!!.isCrtOffPlaying()) {
                        tv!!.cancelCrtOff()
                    }
                }
            }

            if (!powered) {
                /* 3D 模式且手里有最后一帧 → 播关机动画 */
                val r = tv
                val e = egl
                val lastBmp = bitmap
                if (mode && !use3dFallback && r != null && e != null && lastBmp != null) {
                    // 刚好断电这一刻：起点设在下一帧（Web 版 +1000/15 ms）
                    if (lastPowered) {
                        lastPowered = false
                        lastFrame = -1L      // 重新通电时强制重画第一帧
                        /* 只播一次：标记提到字段上，渲染线程重建后不再重播
                           （否则关机状态下切后台再回来会闪出一截动画尾巴）。 */
                        if (!crtOffAlreadyPlayed) {
                            crtOffAlreadyPlayed = true
                            r.startCrtOff(SystemClock.uptimeMillis() + 1000L / 15L)
                        }
                    }
                    if (r.isCrtOffPlaying()) {
                        // 用缓存的最后一帧重绘，着色器按动画参数压扁收缩
                        e.makeCurrent()
                        draw3d(r, lastBmp)
                        e.swapBuffers()
                        Thread.sleep(16)
                        continue
                    }
                    /* 动画播完：再画最后一帧（此时参数已是最终态 = 收成一点），
                       然后停在这里，不再重绘。 */
                }
                if (lastPowered || (mode && !use3dFallback && r != null && !r.isCrtOffPlaying())) {
                    lastPowered = false
                    lastFrame = -1L
                    if (mode && !use3dFallback && r != null && e != null && lastBmp != null) {
                        // 3D：最后再画一次终态（画面已收成点、全黑）
                        e.makeCurrent()
                        draw3d(r, lastBmp)
                        e.swapBuffers()
                    } else {
                        paintBlack(holder)
                    }
                }
                Thread.sleep(16)
                continue
            }
            lastPowered = true
            val frame = emu.frameCount
            if (frame == lastFrame) {
                // 没有新帧：让出一点时间片，避免空转。
                Thread.sleep(4)
                continue
            }
            lastFrame = frame
            val width = emu.frameWidth
            val height = emu.frameHeight
            val buffer = emu.frameBuffer
            if (width <= 0 || height <= 0 || buffer.size < width * height * 4) continue
            var target = bitmap
            if (target == null || target.width != width || target.height != height) {
                target?.recycle()
                target = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap = target
                srcRect.set(0, 0, width, height)
            }
            // 核心帧缓冲是 RGBA，与 ARGB_8888 内存序一致，直接拷贝。
            // 每帧 ByteBuffer.wrap(buffer) 新建对象是渲染主路径上最频繁的小对象分配
            // （50Hz → 每秒 50 个）。但 frameBuffer 可能因换机型/换分辨率被整体替换，
            // 不能一直持有旧引用 —— 所以只在底层数组变了时重建一次 wrapped。
            if (wrappedBacking !== buffer) {
                wrapped = ByteBuffer.wrap(buffer)
                wrappedBacking = buffer
            }
            /* copyPixelsFromBuffer 从 buffer 的**当前位置**开始读，不是从头读：
             * wrap 新建时 position=0，第一帧正常；读后 position 被推到末尾，
             * **复用同一个 buffer 的下一帧就读不到数据** —— 轻则画面空白，重则 Bitmap
             * 内部断言失败直接闪退。所以每次使用前显式 rewind()，与新建 wrap 语义等价且不分配对象。 */
            wrapped.rewind()
            target.copyPixelsFromBuffer(wrapped)

            // ---- 3D 电视路径：完整 pass 链（GLES2）----
            if (mode && !use3dFallback) {
                val e = egl
                val r = tv
                if (e != null && r != null) {
                    e.makeCurrent()
                    draw3d(r, target)
                    e.swapBuffers()
                }
                continue
            }

            // ---- 2D 平面路径：lockCanvas 直接贴图 ----
            var canvas: Canvas? = null
            try {
                canvas = holder.lockCanvas()
                canvas.drawBitmap(target, srcRect, displayRect, paint)
                // 扫描线：叠在画面之上的第二层，用平铺 shader 铺满显示矩形。
                // 只在开启时绘制（scanPaint.shader 为 null 时 drawRect 不产生可见效果，
                // 但仍然省掉这次调用，避免每帧多余开销）。
                if (scanPaint.shader != null) {
                    canvas.drawRect(
                        displayRect.left.toFloat(), displayRect.top.toFloat(),
                        displayRect.right.toFloat(), displayRect.bottom.toFloat(),
                        scanPaint,
                    )
                }
            } catch (_: Exception) {
                // Surface 不可用（销毁中）时跳过这一帧。
            } finally {
                if (canvas != null) runCatching { holder.unlockCanvasAndPost(canvas) }
            }
        }
        // 线程退出：先释放本线程持有的 Surface 资源（EGL 上下文线程绑定，必须在这里放）
        release3d()
        /* 诊断：退出原因一眼可见（线程莫名消失、看门狗补起时能直接看出原因）。 */

        /* 只有「本线程是当前登记的渲染线程」时才回收位图并清字段。
           若 surfaceDestroyed 之后 surfaceCreated 已经起了新线程（它会覆盖
           renderThread 字段），旧线程走到这里就不是登记线程 —— 不许碰共享位图，
           新线程正在用。 */
        val released = synchronized(this) {
            if (renderThread === Thread.currentThread()) {
                if (recycleBitmapOnExit) {
                    recycleBitmapOnExit = false
                    bitmap?.recycle()
                    bitmap = null
                }
                renderThread = null
                true
            } else {
                false
            }
        }

        runningMode = null

        /* 因模式切换而退出 → 在本线程起一个新线程接棒。
         *
         * 为什么不交给 UI 线程起、也不直接在这里同步调用 renderLoop：
         *   · 交给 UI 线程：UI 线程无法知道「旧线程已经彻底放掉 Surface」，
         *     贸然起新线程会和还没退干净的旧线程并发抢 Surface；
         *   · 直接在这里同步递归：新循环不会返回，本线程栈里的旧循环永远挂着，
         *     栈越叠越深。
         * 所以 new Thread 接棒最稳：此刻旧线程已经执行完 release3d，
         * Surface 的所有权已经交还，新线程可以安全接管。 */
        /* rebuilding=true 时**绝不起接棒线程**。
         *
         * 切 3D 的流程是：use3d setter → requestSurfaceRebuild（设 rebuilding=true）
         * → awaitRenderThreadExit 设 rendering=false → 旧线程退出。
         * 旧线程退出若发生在两步之间的窗口，它看到 requestedMode 变了就跳出去并
         * 顺手起个接棒线程，而重建流程马上也要起线程 → 两个线程抢同一个
         * （还是脏的）Surface。用 rebuilding 堵死这个窗口。 */
        if (rebuilding) {
            return
        }
        /* 不能用 `rendering` 当条件：rendering 是共享字段，别的线程（startRenderThread）
           会把它置回 true → 旧线程看到 true 就**再起一个**接棒线程并覆盖 renderThread
           字段 → 线程数 2~3 个抢同一个 Surface。
           只有「刚刚把自己摘干净的那个线程」（released == true）才够格起接棒线程，
           并且起之前再确认没人抢先起过。 */
        /* 接棒必须「还想要画面」且「是模式切换导致的退出」。
         *
         * 否则：`rendering = false` 是外部主动喊停（awaitRenderThreadExit /
         * surfaceDestroyed），旧线程收尾时 released 为 true 且 surface 仍有效，
         * 于是无条件起了一个接棒线程；接棒线程启动时 rendering 仍是 false，
         * `while (rendering)` 一次都不进，立刻又走到这段 → 再起一个 → 无限循环
         * （日志上表现为同一毫秒内交替刷屏，线程数涨到几百个）。
         *
         * 判据（两条件都要）：
         *   · rendering == true  → 没人喊停，渲染意图还在；
         *   · requestedMode != mode → 确实是模式切换让本线程 break 出来的。
         * 主动喊停的退出（rendering == false）**不许自己复活**。
         *
         * 注意：下面不能再拿 `requestedMode != runningMode` 当判据 ——
         * runningMode 在上文已被置 null，Boolean 与 null 比较恒不等，
         * 那个表达式永远是 true。必须用退出前捕获的局部 `mode` 比。 */
        val modeChanged = requestedMode != mode
        val stillWanted = rendering
        if (released && holder.surface.isValid && rendering && modeChanged) {
            synchronized(this) {
                if (renderThread == null || renderThread?.isAlive != true) {
                    renderThread = Thread { renderLoop(holder) }.apply {
                        name = "ember-render"
                        start()
                    }
                }
            }
        } else if (!stillWanted) {
            /* 线程退出了但上层仍要画面（rendering 还是 true 却没接棒，比如 Surface
             * 不可用）→ 异常退出。挂看门狗，Surface 恢复后立刻拉起线程；否则没有任何
             * 入口起线程 → 永久黑屏。主动喊停（rendering == false）也会落在这里，
             * 所以再加一层「确实还有意图」才挂看门狗。 */
            if (rendering && requestedMode == use3d) scheduleRenderWatchdog("线程退出但仍有渲染意图")
        }
    }

    /** 释放 3D 资源。只能在本渲染线程调用。 */
    private fun release3d() {
        tv?.release(); tv = null
        if (coreTex != 0) {
            android.opengl.GLES20.glDeleteTextures(1, intArrayOf(coreTex), 0)
            coreTex = 0
        }
        egl?.release(); egl = null
        coreTexW = 0; coreTexH = 0
    }

    /**
     * 初始化 3D 路径：EGL 上下文 + 纹理对象 + TvRenderer。
     * 只在渲染线程调用。失败返回 false，调用方回退 2D。
     */
    private fun init3d(holder: SurfaceHolder): Boolean {
        /* 注意：Surface 的像素格式**不在渲染线程里设**。
         *
         * holder.setFormat() 会销毁并重建 surface 的缓冲区，进而触发主线程的
         * surfaceChanged 回调；渲染线程里调它，等于在别人回调的中间改它的数据源，
         * 极易撞出竞态（轻则尺寸错乱，重则 Surface 被替换后我们还在用旧的）。
         *
         * 正确做法：format 在构造时 / surfaceCreated（主线程）里就设好，
         * 见 configureSurfaceFormat()。渲染线程只负责「拿已配置好的 Surface 去绑」。 */
        val e = EglCore()

        /* 必须先拿到 Surface 的**真实像素格式**，才能正确选 config。
         *
         * actualFormat 由 surfaceChanged 回调写入；渲染线程可能跑得比回调早，
         * 那时它是 0（未知）。格式未知就选 config，等于又回到"猜"的老路。
         *
         * 所以这里先等格式就绪（最多 1 秒）。等不到也不硬卡：
         * 传 0 进去会按官方默认 8888 走，属于合理兜底。 */
        val fmtDeadline = System.currentTimeMillis() + 1000
        while (actualFormat == 0 && System.currentTimeMillis() < fmtDeadline) {
            Thread.sleep(10)
        }

        if (!e.initContext(surfaceFormat = actualFormat)) {
            report3d("3D 失败: ${e.lastError ?: "EGL 上下文创建失败"}")
            Log.e("EmulatorSurfaceView", "EGL 上下文创建失败：${e.lastError}")
            return false
        }

        /* 等 Surface 有非零尺寸且缓冲就绪（最多 1 秒）。
         * surfaceCreated 只代表 Surface 对象建好，缓冲可能还没挂上；
         * surfaceChanged 才是"缓冲已分配、尺寸已确定"的可靠时机。
         * 尺寸为 0 时绑定必然失败，所以等，不硬撞。 */
        val waitDeadline = System.currentTimeMillis() + 1000
        while (System.currentTimeMillis() < waitDeadline) {
            val f = holder.surfaceFrame
            if (surfaceReady && f.width() > 0 && f.height() > 0) break
            Thread.sleep(10)
        }
        val fr = holder.surfaceFrame
        if (fr.width() <= 0 || fr.height() <= 0) {
            report3d("3D 失败: Surface 尺寸为 0（${fr.width()}x${fr.height()}），布局未落定")
            Log.e("EmulatorSurfaceView", "Surface 尺寸为 0，viewW=$width viewH=$height")
            e.release()
            return false
        }

        /* 关键诊断：直接把 Surface 的**真实**像素格式问出来。
         *
         * 之前所有判断都基于 actualFormat —— 那是 surfaceChanged 回调告诉我们的
         * 系统格式，看起来 fmt=0x1（RGBA_8888）很正确。但 config 的 vid=4
         * 一直是个疑点：在 Android 上 visual id 4 = WINDOW_FORMAT_RGB_565。
         *
         * 也就是说：Surface 说自己是 8888，EGL 选中的 config 却是 565。
         * 这两个值必须一致 —— 不一致时 eglCreateWindowSurface 在多数驱动上
         * 直接返回 EGL_BAD_ALLOC。
         *
         * 这里把两边都打出来，一眼就能看出是不是这个矛盾。 */

        /* 绑定 Surface。
         *
         * 这里**只重试有限的次数**，而且重试前提很明确：EGL_BAD_ALLOC 在
         * 规范的语义是"分配不到资源"，若是时序问题（缓冲刚拆还在重建），
         * 等几十毫秒确实能好转。所以对 3003 重试 3 次；其它错误立即放弃
         * （比如 EGL_BAD_CONFIG 再等也不会自己变好）。
         *
         * 真正解决 Surface 所有权冲突的是上层：切模式时会先
         * requestSurfaceRebuild() 换一个干净的 Surface（见 use3d setter）。
         * 这里只是最后一道保险。 */
        var bound = false
        for (attempt in 1..3) {
            if (e.bindSurface(holder.surface)) { bound = true; break }
            val err = e.lastError ?: ""
            Log.w("EmulatorSurfaceView", "绑定失败第 $attempt 次: $err")
            if (!err.contains("3003", ignoreCase = true)) break
            Thread.sleep(50)
        }
        if (!bound) {
            val f = holder.surfaceFrame
            report3d(
                "3D 失败: surface=${f.width()}x${f.height()} " +
                    "fmt=0x${actualFormat.toString(16)}（${e.lastError}）",
            )
            Log.e("EmulatorSurfaceView", "绑定失败：${e.lastError}")
            e.release()
            return false
        }
        val r = TvRenderer(context.assets)
        if (!r.init()) {
            report3d("3D 失败: ${r.initError ?: "渲染器初始化失败"}")
            e.release()
            return false
        }
        r.resize(e.surfaceWidth(), e.surfaceHeight())
        /* 把布局诊断推到界面上（顶栏状态行会显示，因为实机上不方便看 logcat）。
           内容含画布尺寸/视口尺寸/电视实占宽百分比/两侧留白，正是「左右溢出」的直接证据。 */
        egl = e
        tv = r
        /* 新渲染器的 screenColorMode 初值是 0（彩色）。
           如果用户是「先选了绿屏、再切 3D」，此时 colorMode 已经是 1，
           必须在这里补一次同步 —— 否则切过去还是彩色，得再动一次开关才生效。 */
        r.setScreenColorMode(colorMode)
        // 核心画面纹理：256x240 RGBA，NEAREST（帧缓冲是整数像素，不能插值）
        val arr = IntArray(1)
        android.opengl.GLES20.glGenTextures(1, arr, 0)
        coreTex = arr[0]
        android.opengl.GLES20.glBindTexture(android.opengl.GLES20.GL_TEXTURE_2D, coreTex)
        android.opengl.GLES20.glTexParameteri(
            android.opengl.GLES20.GL_TEXTURE_2D,
            android.opengl.GLES20.GL_TEXTURE_MIN_FILTER, android.opengl.GLES20.GL_NEAREST,
        )
        android.opengl.GLES20.glTexParameteri(
            android.opengl.GLES20.GL_TEXTURE_2D,
            android.opengl.GLES20.GL_TEXTURE_MAG_FILTER, android.opengl.GLES20.GL_NEAREST,
        )
        android.opengl.GLES20.glTexParameteri(
            android.opengl.GLES20.GL_TEXTURE_2D,
            android.opengl.GLES20.GL_TEXTURE_WRAP_S, android.opengl.GLES20.GL_CLAMP_TO_EDGE,
        )
        android.opengl.GLES20.glTexParameteri(
            android.opengl.GLES20.GL_TEXTURE_2D,
            android.opengl.GLES20.GL_TEXTURE_WRAP_T, android.opengl.GLES20.GL_CLAMP_TO_EDGE,
        )
        coreTexW = 0
        coreTexH = 0
        return true
    }

    private fun report3d(msg: String) {
        /* 3D 初始化失败的原因弹一次性 Toast 亮出来（不常驻界面）；
           只对「3D 失败」开头的消息弹。 */
        if (msg.startsWith("3D 失败")) {
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try {
                        android.widget.Toast
                            .makeText(context.applicationContext, msg, android.widget.Toast.LENGTH_LONG)
                            .show()
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * 3D 绘制一帧：适配尺寸 → 补 overscan → 上传 → 跑 pass 链。
     *
     * **① 尺寸适配（闪退原因）**
     * 苹果 II 类与中华学习机的帧是 **560×384**（video-apple2.hpp:88-89
     * `FRAME_WIDTH=560 / FRAME_HEIGHT=384`），而 [frameBufferCache] 若固定为
     * `256*240*4` 的直接缓冲 —— `copyPixelsToBuffer` 遇到 560×384
     * 需要 860160 字节、缓冲只有 245760 字节，直接 BufferOverflowException 崩掉。
     *
     * **② overscan 补齐**
     * `sharpen_vs.vert` 的 `uv.x = floor((256.0*a_2.x + 12.0)/280.0` 写死了
     * 256/280，整条 CRT 管线（stretch/sharpen/screen/TV/combine）也都是按
     * NES 的 256×240 标定的。非 256×240 的画面直接喂进去必然错位。
     *
     * 所以按 Web 版 tvRenderer.ts:1805-1855 的做法，**在入口做一次等比缩放 +
     * 居中 + 补背景色边**，统一适配成 256×240，管线本身一行不改：
     *   · 最近邻采样（不插值），避免引入原管线没有的模糊；
     *   · 补边色取源画面左上角像素，与 overscan 同源；
     *   · 代价：560×384 的水平精度压到 256，苹果 II 的 7px 字符压完约 6px，
     *     文字仍可辨认。
     */
    private fun draw3d(r: TvRenderer, frame: Bitmap) {
        val srcW = frame.width
        val srcH = frame.height
        if (srcW < 1 || srcH < 1) return

        /* ① 缓冲区按**本次实际尺寸**准备，不能固定 256×240 ——
           560×384 的机型会直接越界。只在尺寸变化时重分配。 */
        val needBytes = srcW * srcH * 4
        if (frameBufferCache.capacity() < needBytes) {
            frameBufferCache = ByteBuffer.allocateDirect(needBytes)
                .order(java.nio.ByteOrder.nativeOrder())
        }
        frameBufferCache.rewind()
        frameBufferCache.limit(needBytes)
        frame.copyPixelsToBuffer(frameBufferCache)
        frameBufferCache.rewind()

        /* 源 RGBA 字节（未适配前） */
        val src = frameBufferCache

        android.opengl.GLES20.glBindTexture(android.opengl.GLES20.GL_TEXTURE_2D, coreTex)

        /* ② 统一适配成 INPUT_W × IDX_H（256×240）。
           非该尺寸时才做等比缩放，256×240 走原样路径，不引入任何额外处理。 */
        val fitW = TV_INPUT_W
        val fitH = TV_IDX_H
        val needsFit = (srcW != fitW || srcH != fitH)

        /* 补齐后目标尺寸：256 + 左右各 12 = 280 */
        val padW = fitW + 2 * OVERSCAN_W
        val padH = fitH
        if (coreTexW != padW || coreTexH != padH) {
            coreTexW = padW
            coreTexH = padH
            paddedBuf = ByteBuffer.allocateDirect(padW * padH * 4)
                .order(java.nio.ByteOrder.nativeOrder())
        }
        val dst = paddedBuf!!
        dst.clear()

        /* 补边色取源画面**左上角**像素（与 Web 版 fitBuf 和 overscan 同一思路：
           那是清屏背景色 / PALRAM[0] 同源）。 */
        val bgR = src.get(0)
        val bgG = src.get(1)
        val bgB = src.get(2)

        /* 等比缩放参数：取两方向较小比例，保证整幅放得下，居中。 */
        val ratio = Math.min(fitW.toFloat() / srcW, fitH.toFloat() / srcH)
        val drawW = Math.max(1, Math.min(fitW, Math.round(srcW * ratio)))
        val drawH = Math.max(1, Math.min(fitH, Math.round(srcH * ratio)))
        val offX = (fitW - drawW) / 2
        val offY = (fitH - drawH) / 2

        for (y in 0 until padH) {
            /* 左 overscan */
            repeat(OVERSCAN_W) {
                dst.put(bgR); dst.put(bgG); dst.put(bgB); dst.put(-1)
            }
            /* 画面主体：落在 [offX, offX+drawW) × [offY, offY+drawH)。
               纵向也要等比 —— 否则 560×384 会被拉成扁的。
               注意源缓冲自上而下、目标也自上而下，纵向不翻转（翻转在 stretch.vert 里做一次）。 */
            val inY = y - offY
            for (x in 0 until fitW) {
                val inX = x - offX
                if (needsFit && inY in 0 until drawH && inX in 0 until drawW) {
                    /* 最近邻：取目标像素中心对应的源像素 */
                    /* 最近邻取样：目标像素中心映射回源坐标，再夹到边界内。
                       与 Web 版 tvRenderer.ts:1840 的
                       Math.min(width-1, Math.floor((x+0.5)*width/fitW)) 等价。 */
                    val fx = ((inX + 0.5f) * srcW / drawW).toInt().coerceIn(0, srcW - 1)
                    val fy = ((inY + 0.5f) * srcH / drawH).toInt().coerceIn(0, srcH - 1)
                    val sX = fx
                    val sY = fy
                    val o = (sY * srcW + sX) * 4
                    dst.put(src.get(o)); dst.put(src.get(o + 1)); dst.put(src.get(o + 2)); dst.put(-1)
                } else if (!needsFit && y < srcH && x < srcW) {
                    /* 256×240 原样直拷，一个像素都不动 */
                    val o = (y * srcW + x) * 4
                    dst.put(src.get(o)); dst.put(src.get(o + 1)); dst.put(src.get(o + 2)); dst.put(-1)
                } else {
                    /* 留边（等比缩放后的上下/左右补背景） */
                    dst.put(bgR); dst.put(bgG); dst.put(bgB); dst.put(-1)
                }
            }
            /* 右 overscan */
            repeat(OVERSCAN_W) {
                dst.put(bgR); dst.put(bgG); dst.put(bgB); dst.put(-1)
            }
        }
        dst.position(0)

        android.opengl.GLES20.glTexImage2D(
            android.opengl.GLES20.GL_TEXTURE_2D, 0,
            android.opengl.GLES20.GL_RGBA, padW, padH, 0,
            android.opengl.GLES20.GL_RGBA, android.opengl.GLES20.GL_UNSIGNED_BYTE,
            dst,
        )
        r.draw(coreTex)
    }

    /**
     * 3D 上传用的补齐缓冲区（渲染线程独占）。
     *
     * 尺寸随画面变化，首次使用时按 [draw3d] 里的 padW 分配。
     */
    private var paddedBuf: ByteBuffer? = null

    /** 左右 overscan 宽度：照 es2.cpp 的 OVERSCAN_W = 12。 */
    private val OVERSCAN_W = 12

    /** 每帧纹理上传用的直接缓冲区（渲染线程独占）。 */
    private var frameBufferCache: ByteBuffer =
        ByteBuffer.allocateDirect(256 * 240 * 4).order(java.nio.ByteOrder.nativeOrder())

    /* ⚠️ 必须是 var：非 256×240 的机型（苹果 II / 中华学习机 560×384）
       需要按实际尺寸重新分配，否则 copyPixelsToBuffer 直接越界崩溃。 */
    private var coreTexW = 0
    private var coreTexH = 0
    /**
     * 关机动画是否已经播过（跨渲染线程存活）。
     *
     * 放在字段上而不是渲染循环的局部变量：局部变量每次线程启动都初始化为 true，
     * 切后台回来线程重建时机器已是关机状态 → 又满足「刚断电」→ startCrtOff() 重播。
     * 只有从「开」真正变到「关」的那一刻才播一次；重新开机时在 powerOn 分支里清回 false。
     */
    @Volatile
    private var crtOffAlreadyPlayed = false

    /** 3D 初始化失败后置 true，本轮退回 2D 绘制。 */
    @Volatile
    private var use3dFallback = false

    /**
     * 3D 状态回报给界面，方便不接 logcat 也能一眼看出卡在哪一步：
     *   "off"          —— 2D 模式
     *   "3D 初始化中…"  —— 已进 3D 分支
     *   "3D 就绪"       —— GL 上下文 + 6 个着色器 + 网格全部成功
     *   "3D 失败: xxx" —— 具体失败原因（哪个着色器/哪一步）
     */

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) && android.os.Build.VERSION.SDK_INT >= 26) {
            if (event.actionMasked == MotionEvent.ACTION_DOWN && mouseArea().contains(event.x, event.y)) {
                hoverPos = null
                return captureHost?.click() == true
            }
            if (panelPressedId == null && event.actionMasked != MotionEvent.ACTION_DOWN) return true
        }
        val emu = controller ?: return false
        // 按当前模式的画面矩形换算：2D 是 4:3 内接框，3D 是整个视图
        val rect = activeRect()
        if (rect.isEmpty) return false

        /* ---- 3D 面板控件优先（照 Web 版 handlePanelHit，EmulatorCanvas.tsx:505）----
         * 命中电源键/音量旋钮时**不转发给客机**，否则点面板等于点了一下屏幕。
         * 只在按下这一瞬间判定，后续 MOVE/UP 走面板自己的轻量状态。 */
        if (use3d && !use3dFallback && event.actionMasked == MotionEvent.ACTION_DOWN) {
            val r = tv
            val vp = r?.viewportRect()
            if (r != null && vp != null && vp[2] > 0 && vp[3] > 0) {
                // Surface 坐标 → letterbox 中间那块绘制区域的归一化坐标
                val nx = (event.x - vp[0]) / vp[2].toFloat()
                val ny = (event.y - vp[1]) / vp[3].toFloat()
                if (nx in 0f..1f && ny in 0f..1f) {
                    val hit = r.hitTestPanel(nx, ny)
                    if (hit != null) {
                        panelPressedId = hit.id
                        return true
                    }
                }
            }
        }
        // 面板上按下的后续事件：抬起时触发动作，且一律不再转发给客机
        if (panelPressedId != null) {
            if (event.actionMasked == MotionEvent.ACTION_UP ||
                event.actionMasked == MotionEvent.ACTION_CANCEL
            ) {
                val id = panelPressedId
                panelPressedId = null
                if (event.actionMasked == MotionEvent.ACTION_UP && id != null) {
                    onPanelControl?.invoke(id)
                }
            }
            return true
        }

        fun frameX(x: Float) = ((x - rect.left) / rect.width() * 256f)
            .toInt().coerceIn(0, 255)

        fun frameY(y: Float) = ((y - rect.top) / rect.height() * 240f)
            .toInt().coerceIn(0, 239)

        /* MouseInput 契约里 **x/y（绝对坐标）与 dx/dy（相对位移）是并列的两套**，
         * 不同机型各用一套 ——
         *   · 裕兴（mapper 169）用绝对坐标，自己维护上一帧位置算增量
         *   · 步步高（mapper 171）、小霸王用 dx/dy 当本帧位移
         *     证据：bbg.cpp:200 `applyMouse` 直接 `mouseMotion_.take(mouse)`，
         *     而 MouseMotion::take（bootstrap/hardware/mouse-motion.hpp）只读 dx/dy，
         *     x/y 根本不参与运算。
         *
         * 只送 x/y 而 dx/dy 恒为 0 时，步步高和小霸王收到的位移永远是 0、指针纹丝不动；
         * 裕兴吃绝对坐标所以能用，问题只在特定机型暴露。
         * 两端都须给：记下上一次的帧坐标，每帧算出差值当 dx/dy 一起送。
         */
        val fx = frameX(event.x)
        val fy = frameY(event.y)
        val prev = lastFramePos
        // 第一次触摸（prev == null）没有「上一点」，位移算 0 ——
        // 用 0 而不是把它当成从左上角跳过来，否则按下瞬间指针会飞一段。
        val dx = if (prev == null) 0 else fx - prev.x
        val dy = if (prev == null) 0 else fy - prev.y
        lastFramePos = android.graphics.Point(fx, fy)

        /* 触摸全程走位移路径，坐标送哨兵 -1、hasPointer = false ——
           与 Web 端触摸路径（EmulatorCanvas.tsx handleTouchMove / handleTouchEnd）同一口径。
           绝对坐标路径（hasPointer = true）是给 PC 鼠标未捕获态用的，两者不能混：
           裕兴的 applyMouse 只看 hasPointer 分流，hasPointer 为真时走 setPointer
           （目标 - 当前 的绝对值推进），为假时走 MouseMotion::take 的位移累加。
           触摸板语义要的是位移：指针不跳到手指底下，只按手指挪了多少走多少。 */
        val noPos = -1

        /* 触摸不能「按下即点击」：ACTION_DOWN 就直接发左键按下的话，想挪指针、
         * 拖着画、手指轻微抖动，全都会被客机当成一次点击，误触率极高。
         * 按触摸板标准做法分三步：
         *   1. 按下时**先不发键**，只记下起点，进入「待定」状态；
         *   2. 移动超过阈值（TOUCH_SLOP_PX）→ 判定为「拖」，此后再也不会补发点击；
         *   3. 抬起时若始终没超过阈值、且时长在 TAP_TIMEOUT_MS 内 → 判定为「点」，
         *      这时才补发一次完整的按下+抬起。
         * 位移照常逐帧发送（指针要跟手），只是不再自动附带按键。
         */
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tapStartX = event.x
                tapStartY = event.y
                tapMoved = false
                tapDown = true
                // 触控板语义：下指只是把手放上触摸板，不往客机发任何东西。
                // （Web 端 handleTouchStart 同样只记基准点）
            }

            MotionEvent.ACTION_MOVE -> {
                if (tapDown) {
                    val ddx = event.x - tapStartX
                    val ddy = event.y - tapStartY
                    if (ddx * ddx + ddy * ddy > TOUCH_SLOP_PX * TOUCH_SLOP_PX) {
                        tapMoved = true   // 超阈值：认定是拖，永不补点击
                    }
                }
                // 位移路径：坐标送哨兵，带 hasPointer = false（见上方说明）。
                // 裕兴的 move()、步步高 / 小霸王的 MouseMotion::take 都吃这条。
                emu.sendMouse(0, noPos, noPos, dx, dy, 0, hasPointer = false)
            }

            MotionEvent.ACTION_UP -> {
                // 按下与抬起不能连着两行发：两次调用落在同一帧里会被客机的鼠标矩阵
                // 合并成一次无效状态变化（它每帧只扫一次），点击直接丢了 ——
                // 表现为「触摸完全无法点击、只能拖动」。
                // 所以两者之间留真实间隔（两帧以上），保证客机能采到「按下」那一帧。
                val isTap = tapDown && !tapMoved
                tapDown = false
                tapMoved = false
                lastFramePos = null
                if (isTap) {
                    /* 只发 DOWN，UP 交给下一帧的定时器发：裕兴读鼠标包要走 $4016
                       的时钟位（MouseYuxing::write 移位），按键状态由 syncFrame 每帧
                       锁存到 frameButtons_，loadPacket 才打进包里。DOWN/UP 连发时
                       客机还没采到「按下」就被「抬起」覆盖，点不动。 */
                    emu.sendMouse(1, noPos, noPos, 0, 0, 1, hasPointer = false)   // 按下
                    handler.postDelayed({
                        emu.sendMouse(2, noPos, noPos, 0, 0, 0, hasPointer = false)   // 抬起
                    }, TAP_HOLD_MS)
                } else {
                    // 拖动结束：补一次 UP（Web 端 handleTouchEnd 的 else 分支）
                    emu.sendMouse(2, noPos, noPos, 0, 0, 0, hasPointer = false)
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                // 手势被系统接管（来电、切后台）：不发点击，只收尾。
                tapDown = false
                tapMoved = false
                lastFramePos = null
            }
        }
        return true
    }

    /** 主线程 Handler：点击补发需要跨帧延后，不能用模拟线程的 Looper。 */
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    // ---- 3D 面板交互状态 ----
    /** 当前按住的面板控件 id（null = 没按在面板上）。按下只做视觉反馈，抬起才触发动作。 */
    private var panelPressedId: String? = null

    /** 面板控件动作回调：参数是控件 id（"power" / "volume"）。由 Activity 注入。 */
    var onPanelControl: ((String) -> Unit)? = null

    // ---- 点击/拖动判定状态 ----
    private var tapDown = false
    /** 手指落下的屏幕坐标，用来算是否超出触摸阈值。 */
    private var tapStartX = 0f
    private var tapStartY = 0f
    /** 本次手势是否已超过阈值（判定为拖动）。 */
    private var tapMoved = false

    private companion object {
        /**
         * 触摸阈值（像素）。
         *
         * 取 24dp 在中等密度屏上约 48~72px，与 Android 官方
         * ViewConfiguration.getScaledTouchSlop() 同一量级。
         * 太小仍会误判（手指必然有抖动），太大则「短距离拖」会被当成点击。
         */
        const val TOUCH_SLOP_PX = 36f
        /**
         * 点击补发抬起前的等待（毫秒）。
         *
         * 对齐 Web 版 EmulatorCanvas.tsx:573-575 —— 按下后 `setTimeout(..., 120)`
         * 才补发 UP。120ms 在 60fps 下跨 7 帧，客机一定采得到「按下」那一帧；
         * 太短（比如 80ms）在掉帧时仍有被合并的风险。
         */
        const val TAP_HOLD_MS = 120L
        /** 画面圆角（dp）：与 Compose 侧浮动容器圆角保持一致（MainActivity screenContent 外层 Box）。 */
        const val RADIUS_DP = 8f
    }
}
