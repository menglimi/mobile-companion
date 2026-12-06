package com.menglimi.xingyuan

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import java.lang.ref.WeakReference

/**
 * 玻璃背板快照：把窗口背景（GlassBackgroundDrawable）渲染成一张降采样小图，
 * 供所有 GlassSurface 绘制时按自身在背景上的实际位置取样，
 * 再双线性放大铺回面板 —— 放大即模糊，这就是「隔着一层磨砂玻璃」的全部实现。
 *
 * 为什么不用 RenderEffect.createBlurEffect：它只能模糊 View 自身的内容，
 * 拿不到「背景在别的 View 后面」的画面；做真正的逐帧 backdrop blur
 * 必须快照整棵视图树，minSdk 26 还要准备两套实现。
 * 而玻璃感真正需要的只是让背景的网格与星点在面板后面「糊开」——
 * 降采样 + 双线性放大就是一次廉价的盒式模糊，全版本一条路径，
 * 开销是一张百来像素的小图，重建时机完全可控。
 *
 * 快照按 (背景实例, 尺寸, 漂移相位桶, 强度) 缓存。面板不是每帧重绘，
 * 相位分桶保证背景漂移过一个区间后、下一次面板重绘时快照跟着换新，
 * 而不是永远停在上一个周期。
 */
object GlassBackdrop {
    class Snapshot internal constructor(
        val bitmap: Bitmap,
        val sourceWidth: Int,
        val sourceHeight: Int,
    )

    /** 漂移相位分桶数：桶越多快照越新鲜，重建越频繁。24 桶 = 每漂移 1/24 周期换一张。 */
    private const val PHASE_BUCKETS = 24

    private var cached: Snapshot? = null
    private var sourceRef: WeakReference<GlassBackgroundDrawable>? = null
    private var cachedPhaseBucket = -1
    private var cachedScale = -1

    /**
     * 「玻璃质感」强度 → 降采样倍率（P3 接线）：
     * 28 → 4 倍（轻磨砂，网格隐约可辨），82 → 12 倍（重磨砂，几乎融成色块）。
     * 滑块松手后 smoothRecreate，重建时倍率变化即生效。
     */
    internal fun blurScale(context: android.content.Context): Int {
        val strength = ThemeSettings.glassStrength(context)
        val base = 4 + (strength - 28) * 8 / 54
        return when (Design.glassPerformance(context)) {
            Design.GlassPerformance.FULL -> base
            Design.GlassPerformance.BALANCED -> maxOf(base, 6)
            Design.GlassPerformance.LITE -> maxOf(base, 10)
        }
    }

    /** 主题/尺寸变化时作废快照。重建 Activity 会产生新的背景实例，WeakReference 自然失效，通常无需手动调。 */
    fun invalidate() {
        cached = null
        sourceRef = null
        cachedPhaseBucket = -1
        cachedScale = -1
    }

    /**
     * 从 host 向上找到挂 GlassBackgroundDrawable 的祖先视图，
     * 同时累计 host 相对该祖先的偏移（含滚动容器的 scrollX/Y）。
     * 全部 6 个 Activity 的背景都设在根容器上，所以面板一定能走到。
     */
    private class HostLocation(
        val source: GlassBackgroundDrawable,
        val sourceView: View,
        val offsetX: Float,
        val offsetY: Float,
    )

    private fun locate(host: View): HostLocation? {
        var node: View = host
        var x = 0f
        var y = 0f
        while (true) {
            (node.background as? GlassBackgroundDrawable)?.let {
                return HostLocation(it, node, x, y)
            }
            val parent = node.parent as? View ?: return null
            x += node.left - parent.scrollX
            y += node.top - parent.scrollY
            node = parent
        }
    }

    private fun acquire(
        source: GlassBackgroundDrawable,
        width: Int,
        height: Int,
        scale: Int,
    ): Snapshot? {
        if (width <= 0 || height <= 0) return null
        val bucket = (source.orbPhaseValue * PHASE_BUCKETS).toInt()
        val existing = cached
        if (existing != null &&
            sourceRef?.get() === source &&
            cachedPhaseBucket == bucket &&
            cachedScale == scale &&
            existing.sourceWidth == width &&
            existing.sourceHeight == height
        ) {
            return existing
        }
        val bitmapWidth = (width / scale).coerceAtLeast(1)
        val bitmapHeight = (height / scale).coerceAtLeast(1)
        // 内存吃紧时创建失败就放弃这次取样，面板退回纯半透明，不影响可用性
        val bitmap = runCatching {
            Bitmap.createBitmap(bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return existing
        val canvas = Canvas(bitmap)
        canvas.scale(
            bitmapWidth / width.toFloat(),
            bitmapHeight / height.toFloat(),
        )
        val drew = runCatching { source.draw(canvas) }.isSuccess
        if (!drew) return existing
        val snapshot = Snapshot(bitmap, width, height)
        cached = snapshot
        sourceRef = WeakReference(source)
        cachedPhaseBucket = bucket
        cachedScale = scale
        return snapshot
    }

    private val srcRect = Rect()
    private val dstRect = RectF()

    /**
     * 沿 callback 链向上找宿主 View。
     * GlassSurface 常被包在 RippleDrawable / StateListDrawable 里当背景，
     * 直接 callback as? View 会漏掉所有按钮与卡片，必须爬链。
     */
    private fun hostViewOf(drawable: android.graphics.drawable.Drawable): View? {
        var node: android.graphics.drawable.Drawable? = drawable
        var depth = 0
        while (node != null && depth < 8) {
            (node as? View)?.let { return it }
            node = node.callback as? android.graphics.drawable.Drawable
            depth++
        }
        return null
    }

    /**
     * 在 GlassSurface 的圆角裁剪内画一层模糊背景取样。
     * paint 必须带 FILTER_BITMAP_FLAG，双线性放大就是模糊本体。
     */
    fun drawBehind(
        drawable: android.graphics.drawable.Drawable,
        bounds: Rect,
        canvas: Canvas,
        paint: Paint,
    ) {
        val host = hostViewOf(drawable) ?: return
        if (!host.isAttachedToWindow) return
        val location = locate(host) ?: return
        val scale = blurScale(host.context)
        val snapshot = acquire(location.source, location.sourceView.width, location.sourceView.height, scale) ?: return
        val bitmap = snapshot.bitmap
        val scaleX = bitmap.width.toFloat() / snapshot.sourceWidth
        val scaleY = bitmap.height.toFloat() / snapshot.sourceHeight
        val left = (location.offsetX + bounds.left) * scaleX
        val top = (location.offsetY + bounds.top) * scaleY
        val right = (location.offsetX + bounds.right) * scaleX
        val bottom = (location.offsetY + bounds.bottom) * scaleY
        // 取样区域钳到位图内，避免边缘拉伸伪影
        srcRect.set(
            left.toInt().coerceIn(0, bitmap.width - 1),
            top.toInt().coerceIn(0, bitmap.height - 1),
            right.toInt().coerceIn(1, bitmap.width),
            bottom.toInt().coerceIn(1, bitmap.height),
        )
        dstRect.set(bounds)
        canvas.drawBitmap(bitmap, srcRect, dstRect, paint)
    }
}
