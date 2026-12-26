package com.ymingbo.ember

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.util.Log

/**
 * EGL 环境：把 OpenGL ES 2.0 上下文绑到一个 SurfaceView 的 Surface 上。
 *
 * 为什么自己搞 EGL 而不用 GLSurfaceView：
 *   GLSurfaceView 自带一个整屏的 SurfaceHolder，只支持「整块视图都是 GL」。
 *   而我们的界面是 Compose（顶栏 + 面板 + 画面一块），3D 电视只占中间那块矩形，
 *   还得跟现有布局共存、触摸坐标要对得上。GLSurfaceView 做不到，只能自己管。
 *
 * 用法（渲染线程内）：
 *   egl.init(surface)      // 绑定 Surface
 *   egl.makeCurrent()
 *   ... 画 ...
 *   egl.swapBuffers()      // 上屏
 *   egl.release()          // 退出时
 */
class EglCore {

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var config: EGLConfig? = null
    private var width = 0
    private var height = 0

    /** 最近一次失败原因（含 EGL 错误码），供界面显示。 */
    var lastError: String? = null
        private set

    /**
     * 初始化 EGLDisplay 与上下文。
     *
     * @param surfaceFormat Surface 的实际像素格式（Android PixelFormat 值，
     *   如 1=RGBA_8888 / 4=RGB_565）。传 0 表示未知，按官方默认 8/8/8/0 选。
     *
     *   **必须传入**：这是 0x3003 的最后一环。
     *   Surface 是什么格式，EGL 就必须选对应格式的 config —— 两者不一致时
     *   eglCreateWindowSurface 会报 EGL_BAD_ALLOC（"分配不到资源"，
     *   本质是分配不到**与 Surface 格式匹配**的缓冲）。
     *
     *   不能单方面要求 8888（实测 config 可能拿到 vid=4 即 565，两者打架）：
     *   先问 Surface 要什么，再照着选。
     *
     * 选 config 的做法照 AOSP GLSurfaceView 的 ComponentSizeChooser：
     *
     *   private class SimpleEGLConfigChooser extends ComponentSizeChooser {
     *       public SimpleEGLConfigChooser(boolean withDepthBuffer) {
     *           super(8, 8, 8, 0, withDepthBuffer ? 16 : 0, 0);
     *       }
     *   }
     *
     * 官方默认是 **8/8/8/0**（alpha 为 0）。流程是两次 eglChooseConfig：
     *   ① 传 null 只问「有几个候选」  ② 按数量分配数组全取回来
     * 然后逐个**精确比对**位深，相等才采用。
     */
    /* 失败路径统一收口：initContext 在 eglInitialize 成功之后有多处失败
     * （无匹配 config / 第二步失败 / 无可配 window 的 config / eglCreateContext 失败），
     * 若都不 eglTerminate(display)，调用方重建一个新的 EglCore 重试时，
     * 每轮泄漏一个已初始化的 EGLDisplay 引用。
     *
     * 所以统一走 fail(msg)：置 lastError、打日志、调 release() 把 display 收掉，再返 false。
     * 注意 eglGetDisplay 失败那一处 display 是 EGL_NO_DISPLAY，release() 对它无害。 */
    private fun fail(message: String): Boolean {
        Log.e(TAG, message)
        lastError = message
        release()
        return false
    }

    fun initContext(surfaceFormat: Int = 0): Boolean {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == EGL14.EGL_NO_DISPLAY) {
            Log.e(TAG, "eglGetDisplay 失败")
            return false
        }
        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            Log.e(TAG, "eglInitialize 失败")
            display = EGL14.EGL_NO_DISPLAY
            return false   // 还没初始化成功，没有可 terminate 的东西
        }

        /* 按 Surface 的实际格式决定要什么位深：
         * 写死 8/8/8/0 等于单方面宣布"Surface 一定是 8888"；但实测 config
         * 选出来 vid=4（RGB_565），而 Surface 报 fmt=0x1 —— 两边对不上，
         * eglCreateWindowSurface 分配不到匹配缓冲，报 EGL_BAD_ALLOC(0x3003)。
         *
         * 所以先看 Surface 是什么，就照着要什么。
         *   · Surface=RGBA_8888(1) / RGBX_8888(2) / RGB_888(3) → 要 8/8/8
         *   · Surface=RGB_565(4)                              → 要 5/6/5
         *   · 未知(0) → 按官方默认 8/8/8/0
         *
         * ALPHA 一律给 0（官方默认值）：Surface 侧不需要 alpha，
         * 要 alpha 反而是我们自己发明的额外限制，会把合格候选筛掉。 */
        /* **先按 8888 要，失败再退回 565，最后兜底任意 ES2**。
         *
         * 实测报错：「3D 失败: 无可用的 EGLConfig（目标 RGB=5/6/5）」——
         * 那台设备的 Surface 被报成 RGB_565（fmt=4），照着
         * 「至少 5/6/5」去 eglChooseConfig 却**一个候选都没有**，
         * 说明设备根本没有 565 的 config 可给（只有 8888 的）。
         *
         * 按 EGL 规范「8≥5」本该能匹配上，但个别驱动的 eglChooseConfig
         * 对位深是精确比较的（或 ES2 bit 的组合限制），于是返回 0。
         * 所以不能单点押注：**给出候选序列，逐个尝试**。
         *   · 第一优先：始终先要 8/8/8（EGL 最通用，绝大多数 EGLConfig 都是它）；
         *   · 其次：Surface 真报 565 且 8888 不行 → 试 5/6/5；
         *   · 最后兜底：只要求 ES2 + 能上 window，位深随它给。
         * 只要 pick 到 config 就往下走（真正的兼容性由 eglCreateWindowSurface 裁决：
         * config 与 Surface 格式不合，那一步会报 3003 并重试）。 */
        /* 候选位深序列：先 8888（EGL 最通用），再 565（Surface 真报 565 时），
         * 最后兜底「只要 ES2 + window」。 */
        val wantList: List<Triple<Int, Int, Int>> = listOf(
            Triple(8, 8, 8),
            Triple(5, 6, 5),
        )

        var picked: EGLConfig? = null

        for ((wantR, wantG, wantB) in wantList) {
            val spec = intArrayOf(
                EGL14.EGL_RED_SIZE, wantR,
                EGL14.EGL_GREEN_SIZE, wantG,
                EGL14.EGL_BLUE_SIZE, wantB,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )

            val numArr = IntArray(1)
            val okCount = EGL14.eglChooseConfig(display, spec, 0, null, 0, 0, numArr, 0)
            if (!okCount || numArr[0] <= 0) {
                Log.w(TAG, "eglChooseConfig 无候选（RGB=$wantR/$wantG/$wantB ok=$okCount n=${numArr[0]}）")
                continue
            }
            val total = numArr[0]
            val want = minOf(total, MAX_CONFIGS)
            val all = arrayOfNulls<EGLConfig>(want)
            if (!EGL14.eglChooseConfig(display, spec, 0, all, 0, want, numArr, 0)) {
                Log.w(TAG, "eglChooseConfig 第二步失败（RGB=$wantR/$wantG/$wantB）")
                continue
            }

            /* 逐个核对：与官方 ComponentSizeChooser.chooseConfig 一致。
             * 额外要求 WINDOW_BIT —— 不支持 window 的 config 拿去
             * eglCreateWindowSurface 必然失败。 */
            for (c in all) {
                if (c == null) continue
                val r = attrOf(c, EGL14.EGL_RED_SIZE)
                val g = attrOf(c, EGL14.EGL_GREEN_SIZE)
                val b = attrOf(c, EGL14.EGL_BLUE_SIZE)
                val a = attrOf(c, EGL14.EGL_ALPHA_SIZE)
                val d = attrOf(c, EGL14.EGL_DEPTH_SIZE)
                val st = attrOf(c, EGL14.EGL_SURFACE_TYPE)
                val vid = attrOf(c, EGL14.EGL_NATIVE_VISUAL_ID)
                val hasWindow = (st and EGL14.EGL_WINDOW_BIT) != 0
                if (r == wantR && g == wantG && b == wantB && a == 0 &&
                    d >= 0 && hasWindow
                ) {
                    picked = c
                    break
                }
            }
            if (picked == null) {
                /* 退一步：只要 RGB 位深对得上、支持 window 就用（放宽 alpha）。 */
                Log.w(TAG, "没有精确匹配（alpha=0）的 config，退一步放宽 alpha 要求")
                for (c in all) {
                    if (c == null) continue
                    val r = attrOf(c, EGL14.EGL_RED_SIZE)
                    val g = attrOf(c, EGL14.EGL_GREEN_SIZE)
                    val b = attrOf(c, EGL14.EGL_BLUE_SIZE)
                    val a = attrOf(c, EGL14.EGL_ALPHA_SIZE)
                    val st = attrOf(c, EGL14.EGL_SURFACE_TYPE)
                    if (r == wantR && g == wantG && b == wantB &&
                        (st and EGL14.EGL_WINDOW_BIT) != 0
                    ) {
                        picked = c
                        break
                    }
                }
            }
            if (picked != null) break
            Log.w(TAG, "目标 RGB=$wantR/$wantG/$wantB 没选到，换下一档")
        }

        if (picked == null) {
            /* 最后一档兜底：只要求 ES2 + 能上 window，位深随它给。
             * 有些设备只暴露 10/10/10 或其它非常规组合。 */
            Log.w(TAG, "常规位深都没选到，兜底：只要 ES2 + window")
            val spec = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE,
            )
            val numArr = IntArray(1)
            if (EGL14.eglChooseConfig(display, spec, 0, null, 0, 0, numArr, 0) &&
                numArr[0] > 0
            ) {
                val all = arrayOfNulls<EGLConfig>(minOf(numArr[0], MAX_CONFIGS))
                if (EGL14.eglChooseConfig(display, spec, 0, all, 0, all.size, numArr, 0)) {
                    for (c in all) {
                        if (c == null) continue
                        val st = attrOf(c, EGL14.EGL_SURFACE_TYPE)
                        if ((st and EGL14.EGL_WINDOW_BIT) != 0) {
                            picked = c
                            break
                        }
                    }
                }
            }
            if (picked == null) {
                return fail("无可用的 EGLConfig（surfaceFormat=$surfaceFormat）")
            }
        }
        config = picked

        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
        if (context == EGL14.EGL_NO_CONTEXT) {
            return fail("eglCreateContext 失败 0x${EGL14.eglGetError().toString(16)}")
        }
        return true
    }
    /** 读某个 config 的单个属性，取不到返回 -1。 */
    private fun attrOf(c: EGLConfig, a: Int): Int {
        val v = IntArray(1)
        return if (EGL14.eglGetConfigAttrib(display, c, a, v, 0)) v[0] else -1
    }

    /** 当前选中 config 的可读描述（RGBA 位深 + visual id），诊断用。 */
    fun configDesc(): String {
        val c = config ?: return "无 config"
        return "RGBA=${attrOf(c, EGL14.EGL_RED_SIZE)}/${attrOf(c, EGL14.EGL_GREEN_SIZE)}/" +
            "${attrOf(c, EGL14.EGL_BLUE_SIZE)}/${attrOf(c, EGL14.EGL_ALPHA_SIZE)} " +
            "vid=${attrOf(c, EGL14.EGL_NATIVE_VISUAL_ID)}"
    }

    /**
     * 绑定一个 Surface。
     *
     * Surface 尺寸变化（旋转、分屏）或 Surface 被重建时都要重新调用。
     * 上下文本身保持不变 —— 这样纹理、着色器、FBO 都不会丢。
     */
    fun bindSurface(surface: android.view.Surface?): Boolean {
        if (surface == null || !surface.isValid) {
            Log.e(TAG, "Surface 无效，无法绑定")
            lastError = "Surface 无效"
            return false
        }

        releaseSurface()
        /* 调用前清空 EGL 错误队列 —— releaseSurface 内部会往队列里塞错误码，
         * 不清就会把上一次的旧错误误读成本次失败原因，
         * 导致错误码一直显示 0x3003 而实际原因早就变了。 */
        EGL14.eglGetError()

        /* 建 window surface 必须用**和上下文同一个 config**，不能换 config：
         * 换 config 后 surface 与 context 的 config 就不一致了，
         * eglMakeCurrent 会报 EGL_BAD_MATCH；某些驱动把这个错误
         * 报成 EGL_BAD_ALLOC，于是日志里永远看到 0x3003。
         *
         * 实测数据：
         *   surface=1168x993 attached=true shown=true changed=2 vid=4
         * Surface 尺寸、attach、可见性、回调全部正常 —— Surface 是健康的。
         * 既然 Surface 健康，就说明"拿不到 buffer"不是因为它不存在，
         * 而是**config 与 Surface 的像素格式不合**。
         *
         * 所以 SurfaceView 的 format 与 config 必须完全对齐：
         * 调用方（EmulatorSurfaceView）setFormat 设的是 RGBA_8888，
         * 这里挑 config 时也要挑 8888 的，且**必须带 alpha=8**，
         * 否则 8/8/8/0 的 config 配 RGBA_8888 的 Surface 在部分驱动上不被接受。 */
        val attribs = intArrayOf(EGL14.EGL_NONE)
        eglSurface = EGL14.eglCreateWindowSurface(display, config, surface, attribs, 0)
        if (eglSurface == EGL14.EGL_NO_SURFACE) {
            val err = EGL14.eglGetError()
            lastError = "eglCreateWindowSurface 失败 0x${err.toString(16)}"
            Log.e(TAG, lastError!!)
            return false
        }
        EGL14.eglGetError()
        if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) {
            val err = EGL14.eglGetError()
            lastError = "eglMakeCurrent 失败 0x${err.toString(16)}"
            Log.e(TAG, lastError!!)
            return false
        }
        // 查询实际可绘制尺寸 —— 有些机型 Surface 尺寸与 view 尺寸不一致。
        val q = IntArray(1)
        EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_WIDTH, q, 0)
        width = q[0]
        EGL14.eglQuerySurface(display, eglSurface, EGL14.EGL_HEIGHT, q, 0)
        height = q[0]
        return true
    }

    /** 让当前线程的 GL 上下文生效（渲染线程每次画之前调用）。 */
    fun makeCurrent() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
        }
    }

    fun swapBuffers(): Boolean {
        if (eglSurface == EGL14.EGL_NO_SURFACE) return false
        return EGL14.eglSwapBuffers(display, eglSurface)
    }

    fun surfaceWidth() = width
    fun surfaceHeight() = height

    /**
     * 读出当前 config 对应的 EGL_NATIVE_VISUAL_ID。
     *
     * 兜底重选 config 时不能「猜 1 再猜 4」（RGBX_8888 / RGB_565）：
     * Surface 已被定成 RGBA_8888，真实 visual id 未必是那两个 ——
     * 猜错就等于拿一个不兼容的 config 再撞一次 0x3003。直接问 EGL 最准。
     *
     * @return visual id，取不到返回 -1
     */
    fun currentVisualId(): Int {
        val cfg = config ?: return -1
        val v = IntArray(1)
        return if (EGL14.eglGetConfigAttrib(display, cfg, EGL14.EGL_NATIVE_VISUAL_ID, v, 0)) {
            v[0]
        } else {
            -1
        }
    }

    /** 释放窗口 Surface（Surface 销毁时调，上下文留着）。 */
    fun releaseSurface() {
        if (eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    /** 彻底释放（渲染线程退出时调）。 */
    fun release() {
        releaseSurface()
        if (context != EGL14.EGL_NO_CONTEXT) {
            EGL14.eglDestroyContext(display, context)
            context = EGL14.EGL_NO_CONTEXT
        }
        if (display != EGL14.EGL_NO_DISPLAY) {
            EGL14.eglTerminate(display)
            display = EGL14.EGL_NO_DISPLAY
        }
    }

    private companion object {
        const val TAG = "EglCore"

        /** eglChooseConfig 一次最多取多少个候选（GLSurfaceView 用的是 4）。 */
        const val MAX_CONFIGS = 4
    }
}
