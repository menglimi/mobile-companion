package com.menglimi.xingyuan

import android.animation.ValueAnimator
import android.content.Context
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs

/**
 * 双页横向视差容器：基础页 + 历史页。
 *
 * 通话页（语音/视频）与一起读页共用同一实现，
 * 保证「左滑看历史对话」的手感在两个场景里完全一致。
 *
 * 基础页随滑动后退、缩小并压暗，历史页自右推入并放大；
 * 松手时按位移阈值或甩动速度吸附到最近的一页。
 * 减弱动效开启时直接跳变，不做位移与缩放。
 */
class DualPagePager(context: Context) : FrameLayout(context) {
    /** 落位回调：0 = 基础页，1 = 历史页。 */
    var onPageSettled: ((Int) -> Unit)? = null

    var basePage: View? = null
        set(value) {
            field = value
            layoutPages()
        }
    var historyPage: View? = null
        set(value) {
            field = value
            layoutPages()
        }

    private var position = 0f
    private var dragging = false
    private var downX = 0f
    private var downY = 0f
    private var tracker: VelocityTracker? = null
    private var settle: ValueAnimator? = null

    init {
        clipChildren = false
    }

    val isHistoryShown: Boolean get() = position >= 0.5f

    fun setTarget(target: Float, animated: Boolean = true) {
        val clamped = target.coerceIn(0f, 1f)
        if (clamped == position) {
            layoutPages()
            notifySettled(clamped)
            return
        }
        if (!animated || Design.isReducedMotion(context)) {
            position = clamped
            layoutPages()
            notifySettled(clamped)
            return
        }
        settle?.cancel()
        settle = ValueAnimator.ofFloat(position, clamped).apply {
            duration = DURATION_SETTLE_MS
            interpolator = Design.SpringInterpolator
            addUpdateListener { animation ->
                position = animation.animatedValue as Float
                layoutPages()
            }
            addListener(object : android.animation.Animator.AnimatorListener {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    notifySettled(position)
                }
                override fun onAnimationCancel(animation: android.animation.Animator) = Unit
                override fun onAnimationRepeat(animation: android.animation.Animator) = Unit
                override fun onAnimationStart(animation: android.animation.Animator) = Unit
            })
            start()
        }
    }

    private fun notifySettled(value: Float) {
        onPageSettled?.invoke(if (value >= 0.5f) 1 else 0)
    }

    fun layoutPages() {
        val base = basePage ?: return
        val history = historyPage ?: return
        val pageWidth = width.toFloat().coerceAtLeast(1f)
        val t = position.coerceIn(0f, 1f)
        base.translationX = -pageWidth * BASE_PARALLAX * t
        val scale = 1f - BASE_SHRINK * t
        base.scaleX = scale
        base.scaleY = scale
        base.alpha = 1f - BASE_DIM * t
        history.translationX = pageWidth * (1f - t)
        history.alpha = HISTORY_MIN_ALPHA + (1f - HISTORY_MIN_ALPHA) * t
        val historyScale = HISTORY_MIN_SCALE + (1f - HISTORY_MIN_SCALE) * t
        history.scaleX = historyScale
        history.scaleY = historyScale
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        layoutPages()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        // 多指手势（画面双指缩放、对焦）一律放行给子 view：
        // 手指数量变化后 x 位移会跳，很容易被误判成翻页甩动。
        if (event.pointerCount > 1) {
            dragging = false
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragging && abs(dx) > context.dp(12) && abs(dx) > abs(dy) * 1.3f) {
                    dragging = true
                    settle?.cancel()
                    tracker?.recycle()
                    tracker = VelocityTracker.obtain()
                    tracker?.addMovement(event)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return dragging
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.pointerCount > 1) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                dragging = false
                settle?.cancel()
                tracker?.recycle()
                tracker = VelocityTracker.obtain()
                tracker?.addMovement(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(event)
                val dx = event.x - downX
                val dy = event.y - downY
                if (!dragging && abs(dx) > context.dp(10) && abs(dx) > abs(dy) * 1.3f) dragging = true
                if (dragging) {
                    position = (position - dx / width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                    downX = event.x
                    layoutPages()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                tracker?.addMovement(event)
                tracker?.computeCurrentVelocity(1000)
                val vx = tracker?.xVelocity ?: 0f
                tracker?.recycle()
                tracker = null
                val wasDragging = dragging
                dragging = false
                if (wasDragging) {
                    val flingVelocity = context.dp(900)
                    val target = when {
                        abs(vx) >= flingVelocity -> if (vx < 0f) 1f else 0f
                        position > 0.42f -> 1f
                        else -> 0f
                    }
                    setTarget(target)
                }
                return true
            }
            else -> return false
        }
    }

    override fun onDetachedFromWindow() {
        settle?.cancel()
        tracker?.recycle()
        tracker = null
        super.onDetachedFromWindow()
    }

    private companion object {
        const val DURATION_SETTLE_MS = 340L
        const val BASE_PARALLAX = 0.30f
        const val BASE_SHRINK = 0.05f
        const val BASE_DIM = 0.60f
        const val HISTORY_MIN_ALPHA = 0.30f
        const val HISTORY_MIN_SCALE = 0.94f
    }
}
