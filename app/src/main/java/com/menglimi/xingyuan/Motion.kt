package com.menglimi.xingyuan

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ProgressBar

enum class MotionSide { LEFT, RIGHT, TOP, BOTTOM }

// 私有标记位：避免动画元数据与业务 tag 冲突
private const val TAG_PRESSED = 0x7f0e0001
private const val TAG_BREATHING = 0x7f0e0002
private const val TAG_STAGGERED = 0x7f0e0003
private const val TAG_DRIFTING = 0x7f0e0004
private const val TAG_DRIFT_ANIM = 0x7f0e0005

fun View.fadeIn(duration: Long = Design.DURATION_NORMAL_MS, delay: Long = 0L, onEnd: (() -> Unit)? = null) {
    animate().cancel()
    alpha = 0f
    animate()
        .alpha(1f)
        .setDuration(duration)
        .setStartDelay(delay)
        .setInterpolator(Design.EnterInterpolator)
        .withEndAction { onEnd?.invoke() }
        .start()
}

fun View.fadeOut(duration: Long = Design.DURATION_FAST_MS, onEnd: (() -> Unit)? = null) {
    animate().cancel()
    animate()
        .alpha(0f)
        .setDuration(duration)
        .setInterpolator(Design.ExitInterpolator)
        .withEndAction { onEnd?.invoke() }
        .start()
}

/** 玻璃浮岛入场：轻微缩放配合淡入，减弱动效或低端设备直接淡入。 */
fun View.glassReveal(duration: Long = Design.DURATION_NORMAL_MS) {
    animate().cancel()
    if (Design.glassPerformance(context) == Design.GlassPerformance.LITE) {
        alpha = 1f
        scaleX = 1f
        scaleY = 1f
        return
    }
    alpha = 0f
    scaleX = 0.965f
    scaleY = 0.965f
    animate()
        .alpha(1f)
        .scaleX(1f)
        .scaleY(1f)
        .setDuration(duration)
        .setInterpolator(Design.SpringInterpolator)
        .start()
}

/** 带方向位移的淡入：进入主体内容或面板时使用。 */
fun View.slideIn(
    side: MotionSide = MotionSide.BOTTOM,
    distanceDp: Int = Design.SHIFT_STAGGER_DP,
    duration: Long = Design.DURATION_NORMAL_MS,
    delay: Long = 0L,
) {
    val distance = context.dp(distanceDp).toFloat()
    animate().cancel()
    when (side) {
        MotionSide.LEFT -> translationX = -distance
        MotionSide.RIGHT -> translationX = distance
        MotionSide.TOP -> translationY = -distance
        MotionSide.BOTTOM -> translationY = distance
    }
    alpha = 0f
    animate()
        .alpha(1f)
        .translationX(0f)
        .translationY(0f)
        .setDuration(duration)
        .setStartDelay(delay)
        .setInterpolator(Design.EnterInterpolator)
        .start()
}

/**
 * 交错入场：纵向容器的直属子元素依次上浮淡入。
 * 每个容器只播一次，重复进入页面不重播。
 */
fun ViewGroup.staggerChildren(force: Boolean = false) {
    if (getTag(TAG_STAGGERED) == true && !force) return
    setTag(TAG_STAGGERED, true)
    if (Design.isReducedMotion(context)) return
    val count = childCount.coerceAtMost(10)
    for (index in 0 until count) {
        val child = getChildAt(index)
        if (child.visibility != View.VISIBLE) continue
        child.slideIn(MotionSide.BOTTOM, delay = index * Design.DURATION_STAGGER_MS)
    }
}

/**
 * 按压微反馈：按下轻微缩放，松手弹簧归位。
 * 不消费事件，点击照常分发；已有自定义 touch 监听的控件不要叠加。
 */
fun View.pressScale(pressedScale: Float = 0.97f) {
    if (getTag(TAG_PRESSED) == true) return
    setTag(TAG_PRESSED, true)
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.animate().cancel()
                view.animate()
                    .scaleX(pressedScale)
                    .scaleY(pressedScale)
                    .setDuration(Design.DURATION_TAP_MS)
                    .start()
                false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.animate().cancel()
                view.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(Design.DURATION_SLOW_MS)
                    .setInterpolator(Design.SpringInterpolator)
                    .start()
                false
            }
            else -> false
        }
    }
}

/** 呼吸脉冲：logo、实时圆点等环境元素。减弱动效时不启动。 */
fun View.breathing(maxScale: Float = 1.04f, period: Long = Design.PERIOD_BREATHING_MS): ValueAnimator? {
    if (Design.isReducedMotion(context)) return null
    stopBreathing()
    val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = period
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener { animation ->
            val phase = animation.animatedValue as Float
            val scale = 1f + (maxScale - 1f) * phase
            scaleX = scale
            scaleY = scale
        }
    }
    setTag(TAG_BREATHING, animator)
    animator.start()
    return animator
}

fun View.stopBreathing() {
    (getTag(TAG_BREATHING) as? ValueAnimator)?.cancel()
    setTag(TAG_BREATHING, null)
    scaleX = 1f
    scaleY = 1f
}

/**
 * 主页面容器：替代互斥 visibility 切换。
 * 方向感知的交叉过渡——新页沿切换方向进入，旧页反向退场。
 */
class PageHost(context: Context) : FrameLayout(context) {
    private var current: View? = null
    private val introduced = mutableSetOf<View>()
    var onPageShown: ((View) -> Unit)? = null

    fun install(page: View) {
        page.visibility = GONE
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun show(page: View, direction: Int = 0, animated: Boolean = true) {
        val outgoing = current
        if (outgoing == page) return
        current = page
        val width = width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
        val shift = width * Design.SHIFT_PAGE_FRACTION

        if (!animated || Design.isReducedMotion(context)) {
            outgoing?.visibility = GONE
            outgoing?.alpha = 1f
            outgoing?.translationX = 0f
            page.visibility = VISIBLE
            page.alpha = 1f
            page.translationX = 0f
            onPageShown?.invoke(page)
            return
        }

        outgoing?.let { leaving ->
            leaving.animate().cancel()
            leaving.animate()
                .alpha(0f)
                .translationX(-direction * shift * 0.6f)
                .setDuration(Design.DURATION_FAST_MS)
                .setInterpolator(Design.ExitInterpolator)
                .withEndAction {
                    leaving.visibility = GONE
                    leaving.alpha = 1f
                    leaving.translationX = 0f
                }
                .start()
        }

        val fresh = page !in introduced
        introduced.add(page)
        page.animate().cancel()
        page.visibility = VISIBLE
        page.alpha = 0f
        page.translationX = direction * shift
        page.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(Design.DURATION_NORMAL_MS)
            .setInterpolator(Design.EnterInterpolator)
            .withEndAction { onPageShown?.invoke(page) }
            .start()
        if (fresh) {
            (page as? ViewGroup)?.post { introduceContent(page as ViewGroup) }
        }
    }

    private fun introduceContent(container: ViewGroup) {
        val content = container.getChildAt(0) as? ViewGroup ?: container
        content.staggerChildren()
    }
}

/** 骨架占位：状态刷新时的高光扫过效果。减弱动效下为静态微亮。 */
class ShimmerDrawable(context: Context) : Drawable() {
    /** 高光叠加色：深色下加白、浅色下加暗，保证两种主题里都看得见扫过。 */
    private val sheenRgb = ThemeSettings.tokens(context).glass.overlayRgb
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var translate = 0f
    private val animator = ValueAnimator.ofFloat(-1f, 2f).apply {
        duration = 1_500L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener { animation ->
            translate = animation.animatedValue as Float
            invalidateSelf()
        }
    }

    fun start() {
        if (!animator.isStarted) animator.start()
    }

    fun stop() {
        animator.cancel()
    }

    override fun draw(canvas: Canvas) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) return
        paint.shader = LinearGradient(
            translate * width,
            0f,
            translate * width + width * 0.5f,
            height,
            intArrayOf(
                withAlpha(sheenRgb, 28),
                withAlpha(sheenRgb, 72),
                withAlpha(sheenRgb, 28),
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(0f, 0f, width, height, height / 2f, height / 2f, paint)
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/**
 * 带加载态的按钮容器：加载时以小圆环替代文字。
 * 结束后恢复进入加载前的按钮文字。按钮由调用方传入（沿用组件库样式）。
 */
class LoadingButton(context: Context, val button: android.widget.Button) : FrameLayout(context) {
    private val spinner: ProgressBar
    private var restingText = ""

    init {
        spinner = ProgressBar(context).apply {
            isIndeterminate = true
            visibility = GONE
        }
        addView(button, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(spinner, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
    }

    fun setLoading(loading: Boolean) {
        if (loading) {
            restingText = button.text.toString()
            spinner.visibility = VISIBLE
            button.isEnabled = false
            button.text = ""
        } else {
            spinner.visibility = GONE
            button.isEnabled = true
            if (restingText.isNotBlank()) button.text = restingText
        }
    }
}

/** 主题切换预览：把当前背景快照为浮层，与刷新后的背景交叉淡入。 */
fun Activity.crossfadeBackground(root: View, buildNext: () -> Drawable) {
    val parent = root.parent as? ViewGroup ?: return
    val index = parent.indexOfChild(root)
    if (index < 0 || Design.isReducedMotion(this)) {
        root.background = buildNext()
        return
    }
    val snapshot = ImageView(this).apply {
        setImageDrawable(root.background)
        scaleType = ImageView.ScaleType.FIT_XY
        scaleX = root.scaleX
        scaleY = root.scaleY
        isClickable = false
    }
    parent.addView(snapshot, index + 1, ViewGroup.LayoutParams(root.width, root.height))
    root.background = buildNext()
    snapshot.animate()
        .alpha(0f)
        .setDuration(Design.DURATION_SLOW_MS)
        .setInterpolator(Design.EnterInterpolator)
        .withEndAction { parent.removeView(snapshot) }
        .start()
}

/** 背景缓慢漂移：渐变背景放大后循环平移。减弱动效时不启动。 */
fun View.startBackgroundDrift() {
    if (getTag(TAG_DRIFTING) == true || Design.glassPerformance(context) == Design.GlassPerformance.LITE) return
    setTag(TAG_DRIFTING, true)
    val amplitude = context.dp(18).toFloat()
    val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = Design.PERIOD_BACKGROUND_DRIFT_MS
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = LinearInterpolator()
        addUpdateListener { animation ->
            val phase = animation.animatedValue as Float
            translationX = amplitude * (phase - 0.5f)
            translationY = amplitude * 0.6f * (0.5f - phase)
            // 背景光斑跟着同一条相位漂移，玻璃面板透出来才有可见的色彩位移
            (background as? GlassBackgroundDrawable)?.setOrbPhase(phase)
        }
    }
    setTag(TAG_DRIFT_ANIM, animator)
    animator.start()
}

/** 按小时段返回中文问候，首页头部使用。 */
fun greetingForHour(hour: Int): String = when (hour) {
    in 5..10 -> "早上好"
    in 11..12 -> "中午好"
    in 13..17 -> "下午好"
    in 18..22 -> "晚上好"
    else -> "夜深了"
}
