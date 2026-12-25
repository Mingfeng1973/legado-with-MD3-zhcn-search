package io.legado.app.feature.reader.platform

import android.view.Choreographer
import android.widget.OverScroller

/**
 * 把连续滚动的松手惯性放到原生 Choreographer 帧回调里驱动。
 *
 * 旧路径把 OverScroller 包在 Compose 协程的 withFrameNanos 循环里，松手后第一帧
 * 会受协程调度影响。这里由系统帧回调直接算位移并更新阅读器状态，页面/菜单/选字
 * 仍留在原有阅读器里，只替换惯性内核。
 */
internal class NativeFlingDriver(
    private val scroller: OverScroller,
    private val onFrame: (delta: Float) -> Boolean,
    private val onFinished: () -> Unit,
) {
    private val choreographer = Choreographer.getInstance()
    private var lastY = 0
    private var finished = false
    private var canceled = false

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (finished || canceled) return
            if (!scroller.computeScrollOffset()) {
                finish()
                return
            }
            val y = scroller.currY
            val delta = (y - lastY).toFloat()
            lastY = y
            if (delta != 0f && onFrame(delta)) {
                scroller.abortAnimation()
                finish()
                return
            }
            if (scroller.isFinished) {
                finish()
            } else {
                choreographer.postFrameCallback(this)
            }
        }
    }

    fun start() {
        if (!finished && !canceled) {
            choreographer.postFrameCallback(frameCallback)
        }
    }

    fun cancel() {
        if (canceled || finished) return
        canceled = true
        choreographer.removeFrameCallback(frameCallback)
        scroller.abortAnimation()
    }

    private fun finish() {
        if (finished) return
        finished = true
        choreographer.removeFrameCallback(frameCallback)
        onFinished()
    }
}
