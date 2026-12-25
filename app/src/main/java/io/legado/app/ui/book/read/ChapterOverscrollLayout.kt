package io.legado.app.ui.book.read

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ScrollView
import kotlin.math.abs

/**
 * 在原生 ScrollView 上叠加章节边界阻力。
 *
 * 普通拖动和惯性仍全部由系统 ScrollView 处理。只有滚动到章首/章末、且手指继续向章外拖动时，
 * 父层才接管这一小段手势，把内容按 0.18 阻尼、最多 36dp 拉开；松手原始拖动超过 120dp
 * 才来回调上一个/下一个章节，否则 160ms 回弹。这样既不碰 Compose 的指针协程，也保留
 * 当前连续阅读的章末阻力语义。
 */
class ChapterOverscrollLayout(
    context: Context,
    private val scrollView: ScrollView,
) : FrameLayout(context) {
    var canPullNext: () -> Boolean = { false }
    var canPullPrevious: () -> Boolean = { false }
    var onPullReleased: (direction: Int) -> Unit = {}

    private val density = resources.displayMetrics.density
    private val maxPullPx = 36f * density
    private val switchThresholdPx = 120f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var direction = 0
    private var rawPullPx = 0f
    private var pulling = false
    private var manualScroll = false

    init {
        clipChildren = true
        addView(
            scrollView,
            LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    /**
     * 标准 ScrollView 一旦开始拖动会禁止父层拦截；这里忽略它的禁止请求，
     * 因为本父层只在章首/章末向外拖动时才真正接管，不会抢章内的正常滚动。
     */
    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (!disallowIntercept) super.requestDisallowInterceptTouchEvent(false)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetGesture()
                activePointerId = ev.getPointerId(0)
                downX = ev.x
                downY = ev.y
                lastY = downY
            }

            MotionEvent.ACTION_MOVE -> {
                if (pulling) return true
                val pointerIndex = ev.findPointerIndex(activePointerId)
                if (pointerIndex < 0) return false
                val x = ev.getX(pointerIndex)
                val y = ev.getY(pointerIndex)
                val dy = y - downY
                val dx = x - downX
                if (abs(dy) <= touchSlop || abs(dy) < abs(dx)) return false
                if (dy < 0f && !scrollView.canScrollVertically(1) && canPullNext()) {
                    startPull(1, y)
                } else if (dy > 0f && !scrollView.canScrollVertically(-1) && canPullPrevious()) {
                    startPull(-1, y)
                }
                if (pulling) return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> resetGesture()
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (!pulling) return super.onTouchEvent(ev)
        val pointerIndex = ev.findPointerIndex(activePointerId)
        if (pointerIndex < 0) {
            resetGesture()
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val y = ev.getY(pointerIndex)
                val fingerForward = if (direction == 1) lastY - y else y - lastY
                applyPull(fingerForward)
                lastY = y
                return true
            }

            MotionEvent.ACTION_UP -> {
                val raw = rawPullPx
                val dir = direction
                val manual = manualScroll
                val canRelease = (dir == 1 && canPullNext()) ||
                    (dir == -1 && canPullPrevious())
                resetGesture()
                settleTranslation()
                if (!manual && raw >= switchThresholdPx && canRelease) {
                    onPullReleased(dir)
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                resetGesture()
                settleTranslation()
                return true
            }
        }
        return true
    }

    fun resetBoundaryPull() {
        scrollView.animate().cancel()
        scrollView.translationY = 0f
        resetGesture()
    }

    private fun startPull(targetDirection: Int, y: Float) {
        direction = targetDirection
        rawPullPx = 0f
        manualScroll = false
        pulling = true
        lastY = y
        scrollView.animate().cancel()
        scrollView.translationY = 0f
    }

    private fun applyPull(fingerForward: Float) {
        if (!manualScroll) {
            val nextRaw = rawPullPx + fingerForward
            if (nextRaw > 0f) {
                rawPullPx = nextRaw
                val visual = minOf(nextRaw * 0.18f, maxPullPx)
                scrollView.translationY = if (direction == 1) -visual else visual
                return
            }
            val reversePx = -nextRaw
            rawPullPx = 0f
            manualScroll = true
            scrollView.translationY = 0f
            // 反向拖回正文：补偿刚才被消费的拖动，交给 ScrollView 继续看正文。
            scrollContent(-reversePx)
            return
        }
        scrollContent(fingerForward)
    }

    private fun scrollContent(directionDelta: Float) {
        if (directionDelta == 0f) return
        val scrollDelta = if (direction == 1) directionDelta else -directionDelta
        scrollView.scrollBy(0, scrollDelta.toInt())
    }

    private fun settleTranslation() {
        scrollView.animate().cancel()
        scrollView.animate()
            .translationY(0f)
            .setDuration(160L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun resetGesture() {
        activePointerId = MotionEvent.INVALID_POINTER_ID
        direction = 0
        rawPullPx = 0f
        pulling = false
        manualScroll = false
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
