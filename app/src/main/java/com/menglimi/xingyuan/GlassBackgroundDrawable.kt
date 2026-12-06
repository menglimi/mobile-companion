package com.menglimi.xingyuan

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.net.Uri
import android.animation.ValueAnimator
import java.io.FileInputStream
import kotlin.math.cos
import kotlin.math.sin

/**
 * 玻璃质感背景：底色渐变 + 缓慢漂移的光斑 + 高频细节层 + 顶部光泽。
 *
 * 光斑与细节层是玻璃质感能否被看见的前提：玻璃面板只是半透明加模糊，
 * 如果背后是一片纯平滑渐变，透出来也看不出层次——平滑渐变模糊前后长得一模一样。
 * 所以这里除了几团大半径光斑，还保留了稀疏星点细节：
 * 高频细节才是"模糊"这个动作真正作用的对象，也是半透明面板唯一能透出的东西。
 */
class GlassBackgroundDrawable(private val context: android.content.Context) : Drawable() {
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val orbPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val customBitmap: Bitmap? = loadCustomBitmap(context)

    /** 星点静态不变，只在尺寸变化时重建，避免每帧重算。 */
    private val starPath = Path()
    private var detailWidth = -1f
    private var detailHeight = -1f

    /** 0..1 的漂移相位，由背景漂移动画驱动；关闭动效时保持 0.5 不动。 */
    private var orbPhase = 0.5f
    private var lightAnimator: ValueAnimator? = null

    /** 光斑：相对宽高比例的中心、半径倍率、取色器、强度。 */
    private class Orb(
        val centerX: Float,
        val centerY: Float,
        val radiusScale: Float,
        val driftX: Float,
        val driftY: Float,
        val speed: Float,
        val offset: Float,
        val pick: (ThemeTokens) -> Int,
        val strength: Float,
    )

    /**
     * 半径比原先收小近一半：原来 max(w,h)×0.62 在 852 宽的横屏上是 500px 的巨圆，
     * 配上低 alpha 就退化成一片平缓色晕，看不出"有几团东西在动"。
     */
    private val orbs = listOf(
        Orb(0.18f, 0.22f, 0.40f, 0.10f, 0.07f, 1.0f, 0.0f, { it.accent.base }, 1.0f),
        Orb(0.86f, 0.34f, 0.34f, -0.08f, 0.09f, 0.78f, 0.33f, { it.accent.strong }, 0.9f),
        Orb(0.46f, 0.88f, 0.45f, 0.09f, -0.06f, 0.62f, 0.66f, { it.accent.soft }, 0.95f),
        // 原先取 background.end(#282227)，叠在深底上等于没画；换成强调色才有存在感
        Orb(0.72f, 0.72f, 0.30f, -0.06f, -0.08f, 0.9f, 0.5f, { it.accent.base }, 0.8f),
    )

    private fun dp(value: Float): Float = value * context.resources.displayMetrics.density

    /** 当前漂移相位（0..1）。GlassBackdrop 按相位分桶缓存快照时需要读到它。 */
    val orbPhaseValue: Float
        get() = orbPhase

    fun setOrbPhase(phase: Float) {
        if (phase == orbPhase) return
        orbPhase = phase.coerceIn(0f, 1f)
        invalidateSelf()
    }

    /** 只更新背景光斑相位，不移动宿主 View，因此不会拖动摄像头预览和控件。 */
    fun startLightDrift() {
        if (lightAnimator != null || Design.glassPerformance(context) == Design.GlassPerformance.LITE) return
        lightAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (Design.glassPerformance(context) == Design.GlassPerformance.FULL) {
                Design.PERIOD_BACKGROUND_DRIFT_MS
            } else {
                Design.PERIOD_BACKGROUND_DRIFT_MS * 2L
            }
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { animation -> setOrbPhase(animation.animatedValue as Float) }
            start()
        }
    }

    fun stopLightDrift() {
        lightAnimator?.cancel()
        lightAnimator = null
    }

    /** 光斑静态渐变图：同一主题下每帧只做一次位图缩放，不再新建 RadialGradient。 */
    private val orbSprites = arrayOfNulls<Bitmap>(4)
    private val orbSpriteKeys = IntArray(4) { Int.MIN_VALUE }
    private val orbDst = android.graphics.RectF()

    /** 底色与顶部光泽缓存：只在尺寸/主题变化时重建。 */
    private var shaderWidth = -1f
    private var shaderHeight = -1f
    private var shaderLight = false
    private var shaderAccent = 0

    override fun draw(canvas: Canvas) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        if (width <= 0f || height <= 0f) return

        val tokens = ThemeSettings.tokens(context)
        ensureBaseShaders(width, height, tokens)
        canvas.drawRect(0f, 0f, width, height, basePaint)

        customBitmap?.let { bitmap ->
            imagePaint.alpha = if (tokens.isLight) 178 else 164
            val sourceRatio = bitmap.width.toFloat() / bitmap.height.toFloat()
            val targetRatio = width / height
            val crop = if (sourceRatio > targetRatio) {
                val cropWidth = (bitmap.height * targetRatio).toInt().coerceAtLeast(1)
                val left = ((bitmap.width - cropWidth) / 2).coerceAtLeast(0)
                android.graphics.Rect(left, 0, (left + cropWidth).coerceAtMost(bitmap.width), bitmap.height)
            } else {
                val cropHeight = (bitmap.width / targetRatio).toInt().coerceAtLeast(1)
                val top = ((bitmap.height - cropHeight) / 2).coerceAtLeast(0)
                android.graphics.Rect(0, top, bitmap.width, (top + cropHeight).coerceAtMost(bitmap.height))
            }
            canvas.drawBitmap(bitmap, crop, android.graphics.RectF(0f, 0f, width, height), imagePaint)
        }

        drawOrbs(canvas, width, height, tokens)
        drawDetail(canvas, width, height, tokens)
        canvas.drawRect(0f, 0f, width, height, sheenPaint)
    }

    private fun ensureBaseShaders(width: Float, height: Float, tokens: ThemeTokens) {
        if (width == shaderWidth && height == shaderHeight &&
            shaderLight == tokens.isLight && shaderAccent == tokens.accent.base
        ) {
            return
        }
        shaderWidth = width
        shaderHeight = height
        shaderLight = tokens.isLight
        shaderAccent = tokens.accent.base
        basePaint.shader = LinearGradient(
            0f,
            0f,
            width,
            height,
            intArrayOf(
                tokens.background.start,
                tokens.background.middle,
                tokens.background.end,
            ),
            floatArrayOf(0f, 0.54f, 1f),
            Shader.TileMode.CLAMP,
        )
        sheenPaint.shader = LinearGradient(
            0f,
            0f,
            0f,
            height * 0.62f,
            intArrayOf(tokens.background.sheen, Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP,
        )
    }

    private fun drawOrbs(canvas: Canvas, width: Float, height: Float, tokens: ThemeTokens) {
        val baseRadius = kotlin.math.max(width, height)
        val twoPi = (Math.PI * 2).toFloat()
        orbs.forEachIndexed { index, orb ->
            val angle = twoPi * (orbPhase * orb.speed + orb.offset)
            val cx = (orb.centerX + cos(angle) * orb.driftX) * width
            val cy = (orb.centerY + sin(angle) * orb.driftY) * height
            val radius = baseRadius * orb.radiusScale
            val color = orb.pick(tokens)
            // 光斑整体提亮（96→156 / 74→118）。注意这里把 strength 提到括号外：
            // 原来写法是 `if (isLight) 74f else 96f * strength`，浅色分支根本没乘 strength，
            // 是个运算符优先级 bug，浅色下四个光斑亮度完全一样。
            val alpha = ((if (tokens.isLight) 118f else 156f) * orb.strength)
                .toInt()
                .coerceIn(0, 255)
            val sprite = orbSprite(index, color, alpha)
            orbDst.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawBitmap(sprite, null, orbDst, orbPaint)
        }
    }

    /**
     * 把径向渐变烘焙成一张 128px 小图。
     * 背景每帧都在动，如果每帧新建 4 个 RadialGradient，GC 会跟着漂移动画一起抖；
     * 位图缩放则完全走 GPU 采样，成本稳定。
     */
    private fun orbSprite(index: Int, color: Int, alpha: Int): Bitmap {
        val key = (alpha shl 24) or (color and 0x00FFFFFF)
        orbSprites[index]?.let { if (orbSpriteKeys[index] == key) return it }
        val size = ORB_SPRITE_SIZE
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            size / 2f,
            size / 2f,
            size / 2f,
            Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color)),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint)
        orbSprites[index] = bitmap
        orbSpriteKeys[index] = key
        return bitmap
    }

    /**
     * 高频细节层：稀疏星点。
     *
     * 这是玻璃质感能成立的前提。半透明面板透出来的如果只是平滑渐变，
     * 加不加模糊都看不出差别；有了这层可辨识的线条与点，
     * 面板覆盖上去时才有"隔着一层"的层次，将来接真模糊也才有东西可糊。
     */
    private fun drawDetail(canvas: Canvas, width: Float, height: Float, tokens: ThemeTokens) {
        ensureDetail(width, height)
        if (starPath.isEmpty) return

        // 自定义壁纸上不再叠加方格，避免网格破坏图片主体；保留少量星点维持玻璃层次。

        starPaint.shader = null
        starPaint.style = Paint.Style.FILL
        starPaint.color = withAlpha(tokens.accent.base, if (tokens.isLight) 58 else 82)
        canvas.drawPath(starPath, starPaint)
    }

    /**
     * 星点只依赖尺寸，不依赖主题色（颜色在 draw 时取），
     * 所以只需在 bounds 变化时重建一次。
     */
    private fun ensureDetail(width: Float, height: Float) {
        if (width == detailWidth && height == detailHeight && !starPath.isEmpty) return
        detailWidth = width
        detailHeight = height

        starPath.reset()
        // 固定种子：重建布局时星点位置保持一致，不会每次旋转屏幕都跳一次
        val random = java.util.Random(0x5EED)
        val cell = dp(46f)
        val count = if (cell <= 0f) 0 else {
            ((width * height) / (cell * cell)).toInt().coerceIn(24, 90)
        }
        for (index in 0 until count) {
            val px = random.nextFloat() * width
            val py = random.nextFloat() * height
            val radius = dp(0.8f) + random.nextFloat() * dp(1.4f)
            starPath.addCircle(px, py, radius, Path.Direction.CW)
        }
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        // 尺寸变了就作废细节层，下次 draw 重建
        detailWidth = -1f
        detailHeight = -1f
    }

    override fun setAlpha(alpha: Int) {
        basePaint.alpha = alpha
        sheenPaint.alpha = alpha
        orbPaint.alpha = alpha
        starPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        basePaint.colorFilter = colorFilter
        sheenPaint.colorFilter = colorFilter
        orbPaint.colorFilter = colorFilter
        starPaint.colorFilter = colorFilter
    }

    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    private fun loadCustomBitmap(context: android.content.Context): Bitmap? {
        val uriText = ThemeSettings.backgroundUri(context)
        if (uriText.isBlank()) return null
        return runCatching {
            val uri = Uri.parse(uriText)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openBitmapStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val maxDimension = 1800
            var sample = 1
            while (bounds.outWidth / sample > maxDimension || bounds.outHeight / sample > maxDimension) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            openBitmapStream(context, uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        }.getOrNull()
    }

    private fun openBitmapStream(context: android.content.Context, uri: Uri): java.io.InputStream? {
        if (uri.scheme == "file") {
            val path = uri.path ?: return null
            return FileInputStream(path)
        }
        return context.contentResolver.openInputStream(uri)
    }

    private companion object {
        /** 光斑贴图边长：再大也看不出差别，128 足够覆盖最重的磨砂档位。 */
        const val ORB_SPRITE_SIZE = 128
    }
}
