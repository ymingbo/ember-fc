package com.ymingbo.ember

import android.os.Build
import android.view.MotionEvent
import android.view.View

/** 保持 Compose 宿主不变。系统可能把捕获事件发给窗口或当前焦点视图。 */
internal class WindowCaptureRoot(private val decor: View) {
    private var surface: EmulatorSurfaceView? = null
    private var fullscreen = false
    private var manual = false
    private var blocked = false
    private var requested = false
    // 系统异步确认释放，中键、失焦和退出全屏可能先后请求同一次释放。
    private var releasing = false
    private var pendingRequest = false
    private val enabled get() = !blocked && (fullscreen || manual)

    fun attach(view: EmulatorSurfaceView) {
        if (surface === view) return
        if (Build.VERSION.SDK_INT >= 26) {
            surface?.setOnCapturedPointerListener(null)
            decor.setOnCapturedPointerListener { _, e -> receive(e) }
            view.setOnCapturedPointerListener { _, e -> receive(e) }
        }
        surface = view
        requestLater()
    }

    fun configure(full: Boolean, modal: Boolean) {
        if (fullscreen != full || modal) manual = false
        fullscreen = full
        blocked = modal
        if (enabled) requestLater() else release()
    }

    fun click(): Boolean {
        if (blocked || Build.VERSION.SDK_INT < 26) return false
        manual = !fullscreen
        requestLater()
        return true
    }

    private fun requestLater() {
        val v = surface ?: return
        if (!enabled || Build.VERSION.SDK_INT < 26) return
        if (releasing) {
            pendingRequest = true
            return
        }
        v.post {
            if (surface !== v || releasing || !enabled || !v.isAttachedToWindow || !v.hasWindowFocus()) return@post
            v.isFocusableInTouchMode = true
            v.requestFocus()
            requested = true
            if (!v.hasPointerCapture()) v.requestPointerCapture()
        }
    }

    fun changed(active: Boolean) {
        if (active) {
            if (!enabled) release()
            return
        }
        val retry = releasing && enabled && pendingRequest
        releasing = false
        pendingRequest = false
        if (requested) surface?.controller?.releaseCapturedMouse()
        requested = false
        if (retry) requestLater()
    }

    fun focus(view: EmulatorSurfaceView, focused: Boolean) {
        if (surface !== view) return
        if (focused) requestLater() else release()
    }

    fun release() {
        manual = false
        pendingRequest = false
        if (releasing) return
        if (Build.VERSION.SDK_INT >= 26 && (requested || captured())) {
            releasing = captured()
            requested = false
            decor.releasePointerCapture()
            surface?.controller?.releaseCapturedMouse()
        }
        surface?.let { if (it.isFocusableInTouchMode) it.isFocusableInTouchMode = false }
    }

    fun captured() = Build.VERSION.SDK_INT >= 26 && decor.hasPointerCapture()

    fun receive(e: MotionEvent): Boolean {
        if (releasing || !enabled || !captured()) return false
        val view = surface ?: return false
        if (e.actionMasked == MotionEvent.ACTION_CANCEL ||
            (e.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && e.actionButton == MotionEvent.BUTTON_TERTIARY)) {
            release()
            if (fullscreen) view.onRequestExitFullscreen?.invoke()
            return true
        }
        return view.onWindowCapturedPointer(e)
    }
}
