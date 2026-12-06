package com.menglimi.xingyuan

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.Interpolator

/**
 * 设计与动效 Token。玻璃拟态进化的几何与节奏集中在这里，
 * 组件库与动效层不得各自硬编码时长或圆角。
 */
object Design {
    // 表面圆角（旧版统一 8dp）
    const val RADIUS_CARD_DP = 20
    const val RADIUS_BUTTON_DP = 14
    const val RADIUS_FIELD_DP = 12
    const val RADIUS_ISLAND_DP = 28
    const val RADIUS_SHEET_DP = 26

    // 动效时长
    const val DURATION_TAP_MS = 90L
    const val DURATION_FAST_MS = 160L
    const val DURATION_NORMAL_MS = 240L
    const val DURATION_SLOW_MS = 360L
    const val DURATION_SHEET_MS = 300L
    const val DURATION_STAGGER_MS = 40L

    // 环境动效周期
    const val PERIOD_BREATHING_MS = 3600L
    const val PERIOD_BACKGROUND_DRIFT_MS = 24_000L

    // 位移幅度
    const val SHIFT_STAGGER_DP = 14
    const val SHIFT_PAGE_FRACTION = 0.10f

    private val enterInterpolatorHolder = DecelerateInterpolator(1.6f)

    /** 进入动效：先快后缓，配合 240ms 标准时长。 */
    val EnterInterpolator: Interpolator get() = enterInterpolatorHolder

    /** 退出动效：先慢后快。 */
    val ExitInterpolator: Interpolator get() = AccelerateInterpolatorHolder

    private object AccelerateInterpolatorHolder : Interpolator {
        private val inner = android.view.animation.AccelerateInterpolator(1.4f)
        override fun getInterpolation(input: Float): Float = inner.getInterpolation(input)
    }

    /** 连续操作（指示器归位）用轻微过冲。 */
    val SpringInterpolator: Interpolator
        get() = android.view.animation.OvershootInterpolator(1.12f)

    /**
     * 用户关闭系统动画（ANIMATOR_DURATION_SCALE=0）时视为减弱动效：
     * 循环类环境动效不启动，交错入场直接落到终态。
     * ValueAnimator 本身已按系统缩放，其余瞬时路径由该开关决定。
     */
    fun isReducedMotion(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f,
        ) == 0f
    }.getOrDefault(false)

    /**
     * 玻璃效果的设备级档位。沉浸材质不是越多越好：低内存设备减少快照和
     * 连续光效，普通设备保留局部动效，高端设备才使用完整的光感层。
     */
    enum class GlassPerformance { FULL, BALANCED, LITE }

    fun glassPerformance(context: Context): GlassPerformance {
        if (isReducedMotion(context)) return GlassPerformance.LITE
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val lowRam = activityManager?.isLowRamDevice == true
        val memoryClass = runCatching { activityManager?.memoryClass ?: 256 }.getOrDefault(256)
        if (lowRam || memoryClass < 192) return GlassPerformance.LITE
        return if (android.os.Build.VERSION.SDK_INT >= 31) {
            GlassPerformance.FULL
        } else {
            GlassPerformance.BALANCED
        }
    }
}

/** 主题切换时避免 recreate() 瞬时跳变：先淡出再重建，新实例淡入。 */
private var pendingFadeIn = false

fun Activity.smoothRecreate() {
    pendingFadeIn = true
    if (Design.isReducedMotion(this) || isFinishing || isDestroyed) {
        runCatching { recreate() }
        return
    }
    val decor = window?.decorView ?: run {
        runCatching { recreate() }
        return
    }
    decor.animate().cancel()
    decor.animate()
        .alpha(0f)
        .setDuration(Design.DURATION_FAST_MS)
        .withEndAction {
            // 淡出期间标记可能被其他实例消费，重建前重新确认
            pendingFadeIn = true
            runCatching { recreate() }
        }
        .start()
}

/**
 * 在 onCreate 的 setContentView 之后调用；消费淡入标记。
 * recreate() 会复用同一个 window：淡出的是 decorView，
 * 恢复动画也必须作用于 decorView，只动内容根会留下常暗的窗口。
 */
fun Activity.applyPendingFadeIn(root: View) {
    if (!pendingFadeIn) return
    pendingFadeIn = false
    val decor = window?.decorView ?: return
    decor.animate().cancel()
    root.alpha = 1f
    decor.animate()
        .alpha(1f)
        .setDuration(if (Design.isReducedMotion(this)) 0L else Design.DURATION_SLOW_MS)
        .setInterpolator(Design.EnterInterpolator)
        .start()
}
