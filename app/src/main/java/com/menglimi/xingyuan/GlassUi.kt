package com.menglimi.xingyuan

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.Switch
import android.widget.TextView
import kotlin.math.roundToInt

fun Context.dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

/**
 * 透穿系统栏，并按当前明暗模式调整系统栏图标颜色。
 * 浅色主题下状态栏与导航栏图标必须转为深色，否则会白底白字看不见。
 */
fun enableGlassEdgeToEdge(window: Window) {
    window.statusBarColor = Color.TRANSPARENT
    window.navigationBarColor = Color.TRANSPARENT
    // Some OEM Android 11+ builds expose a Window before its DecorView exists.
    // Reading Window.insetsController there crashes activity initialization.
    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
    // 真正贴边：内容自己消费 systemBars/cutout insets，背景与摄像头预览才能铺满。
    if (Build.VERSION.SDK_INT >= 30) {
        window.setDecorFitsSystemWindows(false)
    } else {
        @Suppress("DEPRECATION")
        run {
            val decor = window.decorView
            decor.systemUiVisibility = decor.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }
    // 冷启动时的窗口底色跟随主题，避免浅色主题先闪一下深底
    window.setBackgroundDrawable(ColorDrawable(ThemeSettings.tokens(window.context).background.start))
    applySystemBarAppearance(window)
}

@Suppress("DEPRECATION")
private fun applySystemBarAppearance(window: Window) {
    val light = ThemeSettings.isLight(window.context)
    val decor = window.decorView
    val apply = {
        val current = decor.systemUiVisibility
        val lightStatus = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        val lightNav = if (Build.VERSION.SDK_INT >= 26) View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR else 0
        decor.systemUiVisibility = if (light) {
            current or lightStatus or lightNav
        } else {
            // 低版本上没有导航栏常量，用全 1 做掩码避免误清其它标志位
            current and lightStatus.inv() and (if (Build.VERSION.SDK_INT >= 26) lightNav.inv() else -1)
        }
        if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                window.insetsController?.setSystemBarsAppearance(
                    if (light) mask else 0,
                    mask,
                )
            }
        }
    }
    if (decor.isAttachedToWindow) apply() else decor.post(apply)
}

fun applyGlassSystemInsets(view: View) {
    val initialLeft = view.paddingLeft
    val initialTop = view.paddingTop
    val initialRight = view.paddingRight
    val initialBottom = view.paddingBottom
    view.setOnApplyWindowInsetsListener { target, insets ->
        val left: Int
        val top: Int
        val right: Int
        val bottom: Int
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val bars =
            insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            left = bars.left
            top = bars.top
            right = bars.right
            bottom = bars.bottom
        } else {
            @Suppress("DEPRECATION")
            left = insets.systemWindowInsetLeft
            @Suppress("DEPRECATION")
            top = insets.systemWindowInsetTop
            @Suppress("DEPRECATION")
            right = insets.systemWindowInsetRight
            @Suppress("DEPRECATION")
            bottom = insets.systemWindowInsetBottom
        }
        target.setPadding(
            initialLeft + left,
            initialTop + top,
            initialRight + right,
            initialBottom + bottom,
        )
        insets
    }
    view.requestApplyInsets()
}

/**
 * 可动画着色的玻璃表面。
 *
 * 玻璃感来自五层叠加，缺一层就会退化成普通半透明色块：
 * 0. 背景取样层 —— 把面板背后的背景降采样放大糊开（真·磨砂的前提）；
 * 1. 半透明渐变填充 —— 让背后的光斑透出来；
 * 2. 描边 —— 界定边界，浅色下靠深色收边；
 * 3. 顶部内高光 —— 玻璃上沿的镜面反射，立体感主要来源；
 * 4. 底部内暗边 —— 玻璃下沿的厚度与投影。
 * 另有全局共享的噪点瓦片提供磨砂颗粒。
 *
 * 记录当前底色以便在状态切换时平滑过渡
 * （系统 GradientDrawable 在 API 29 以下读不回颜色）。
 */
class GlassSurface(private val context: Context) : android.graphics.drawable.Drawable() {
    private val fill = GradientDrawable()
    private val highlightPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val shadePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val grainPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val sweepPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val sweepMatrix = android.graphics.Matrix()

    /** 背景取样层：FILTER_BITMAP 是关键，双线性放大就是模糊本体。 */
    private val backdropPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
    private val clipPath = android.graphics.Path()
    private val rectF = android.graphics.RectF()
    private var highlightShader: android.graphics.Shader? = null
    private var shadeShader: android.graphics.Shader? = null
    private var shaderWidth = -1f
    private var shaderHeight = -1f
    private var highlightHeight = 1f
    private var shadeHeight = 1f
    private var sweepShader: android.graphics.Shader? = null
    private var sweepProgress = 0f
    private var sweepAnimator: ValueAnimator? = null

    private var surfaceTint: Int = ThemeSettings.surfaceTint(context)
    private var surfaceEnd: Int = ThemeSettings.tokens(context).glass.fillEnd
    private var tintAnimator: ValueAnimator? = null
    private var radiusPx = context.dp(Design.RADIUS_CARD_DP).toFloat()
    private var highlightColor = ThemeSettings.tokens(context).glass.highlight
    private var shadeColor = withAlpha(ThemeSettings.tokens(context).glass.overlayRgb, 26)

    init {
        fill.orientation = GradientDrawable.Orientation.TL_BR
    }

    /**
     * 描边默认取当前主题的玻璃描边：深色下是白色提边，
     * 浅色下自动换成深色收边，调用方不传即可跟随主题。
     */
    fun configure(
        radiusDp: Int,
        tintColor: Int,
        strokeColor: Int = ThemeSettings.tokens(context).glass.stroke,
        endColor: Int? = null,
    ) {
        val tokens = ThemeSettings.tokens(context)
        surfaceTint = tintColor
        surfaceEnd = endColor ?: tokens.glass.fillEnd
        highlightColor = tokens.glass.highlight
        shadeColor = withAlpha(tokens.glass.overlayRgb, if (tokens.isLight) 30 else 46)
        radiusPx = context.dp(radiusDp).toFloat()
        fill.cornerRadius = radiusPx
        fill.setStroke(context.dp(1), strokeColor)
        invalidateShaders()
        applyColors()
    }

    private fun applyColors() {
        fill.setColors(intArrayOf(surfaceTint, surfaceEnd))
        invalidateSelf()
    }

    fun animateTintTo(target: Int, duration: Long = Design.DURATION_SLOW_MS) {
        tintAnimator?.cancel()
        if (Design.isReducedMotion(context)) {
            surfaceTint = target
            applyColors()
            return
        }
        tintAnimator = ValueAnimator.ofArgb(surfaceTint, target).apply {
            setDuration(duration)
            addUpdateListener { animation ->
                surfaceTint = animation.animatedValue as Int
                applyColors()
            }
            start()
        }
    }

    /**
     * 局部边缘流光。默认关闭，只有通话页等少量关键浮岛显式开启，
     * 避免所有卡片各自开动画造成无意义的 GPU 和重绘开销。
     */
    fun startLightSweep() {
        if (sweepAnimator != null || Design.glassPerformance(context) != Design.GlassPerformance.FULL) return
        sweepAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 4600L
            repeatCount = ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { animation ->
                sweepProgress = animation.animatedValue as Float
                invalidateSelf()
            }
            start()
        }
    }

    fun stopLightSweep() {
        sweepAnimator?.cancel()
        sweepAnimator = null
        sweepProgress = 0f
        invalidateSelf()
    }

    override fun draw(canvas: android.graphics.Canvas) {
        val bounds = bounds
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        if (w <= 0f || h <= 0f) return

        val inset = fillStrokeInset()
        rectF.set(bounds.left + inset, bounds.top + inset, bounds.right - inset, bounds.bottom - inset)
        val innerRadius = (radiusPx - inset).coerceAtLeast(0f)

        clipPath.reset()
        clipPath.addRoundRect(rectF, innerRadius, innerRadius, android.graphics.Path.Direction.CW)

        val saved = canvas.save()
        canvas.clipPath(clipPath)

        // 背景取样层：面板背后的网格与星点在这里先糊开，
        // 之后的半透明填充、噪点、高光都叠在它上面——这才是「磨砂」的层次来源
        backdropPaint.shader = null
        GlassBackdrop.drawBehind(this, bounds, canvas, backdropPaint)

        fill.draw(canvas)
        canvas.translate(rectF.left, rectF.top)
        val innerW = rectF.width()
        val innerH = rectF.height()
        ensureShaders(innerW, innerH)

        // 磨砂颗粒：真实毛玻璃的漫反射特征，让平面不至于像纯色塑料
        val grain = grainShader()
        if (grain != null) {
            grainPaint.shader = grain
            canvas.drawRect(0f, 0f, innerW, innerH, grainPaint)
        }

        // 顶部内高光：玻璃上沿的镜面反射
        highlightPaint.shader = highlightShader
        canvas.drawRect(0f, 0f, innerW, highlightHeight, highlightPaint)

        // 底部内暗边：玻璃下沿的厚度
        shadePaint.shader = shadeShader
        canvas.drawRect(0f, innerH - shadeHeight, innerW, innerH, shadePaint)

        val sweep = sweepShader
        if (sweep != null && sweepAnimator != null) {
            sweepMatrix.setTranslate((sweepProgress * 2f - 1f) * innerW, 0f)
            sweep.setLocalMatrix(sweepMatrix)
            sweepPaint.shader = sweep
            canvas.drawRect(0f, 0f, innerW, innerH, sweepPaint)
        }

        canvas.restoreToCount(saved)
    }

    /**
     * 渐变只在尺寸变化时重建。
     * draw() 每帧都可能被调用（列表滚动、按压动画、入场动画），
     * 每帧 new 两个 LinearGradient 会造成明显的 GC 压力。
     */
    private fun ensureShaders(width: Float, height: Float) {
        if (width == shaderWidth && height == shaderHeight && highlightShader != null) return
        shaderWidth = width
        shaderHeight = height
        highlightHeight = (height * 0.5f).coerceAtMost(context.dp(28).toFloat()).coerceAtLeast(1f)
        shadeHeight = (height * 0.42f).coerceAtMost(context.dp(22).toFloat()).coerceAtLeast(1f)
        highlightShader = android.graphics.LinearGradient(
            0f,
            0f,
            0f,
            highlightHeight,
            highlightColor,
            android.graphics.Color.TRANSPARENT,
            android.graphics.Shader.TileMode.CLAMP,
        )
        shadeShader = android.graphics.LinearGradient(
            0f,
            height - shadeHeight,
            0f,
            height,
            android.graphics.Color.TRANSPARENT,
            shadeColor,
            android.graphics.Shader.TileMode.CLAMP,
        )
        sweepShader = android.graphics.LinearGradient(
            -width,
            0f,
            width,
            0f,
            intArrayOf(
                android.graphics.Color.TRANSPARENT,
                withAlpha(highlightColor, 42),
                android.graphics.Color.TRANSPARENT,
            ),
            floatArrayOf(0.18f, 0.5f, 0.82f),
            android.graphics.Shader.TileMode.CLAMP,
        )
    }

    private fun invalidateShaders() {
        highlightShader = null
        shadeShader = null
        sweepShader = null
        shaderWidth = -1f
        shaderHeight = -1f
    }

    /** 噪点瓦片全局共享，BitmapShader 与尺寸无关，同样只需建一次。 */
    private fun grainShader(): android.graphics.Shader? {
        GRAIN_SHADER?.let { return it }
        val tile = grainTile() ?: return null
        val shader = android.graphics.BitmapShader(
            tile,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT,
        )
        GRAIN_SHADER = shader
        return shader
    }

    private fun grainTile(): android.graphics.Bitmap? = runCatching {
        GRAIN_TILE ?: run {
            val size = 64
            val bitmap = android.graphics.Bitmap.createBitmap(
                size,
                size,
                android.graphics.Bitmap.Config.ARGB_8888,
            )
            val random = java.util.Random(20260831)
            val pixels = IntArray(size * size)
            for (index in pixels.indices) {
                val level = random.nextInt(256)
                // 极低不透明度的单色噪点，只提供颗粒感，不改变整体明度
                pixels[index] = android.graphics.Color.argb(14, level, level, level)
            }
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            GRAIN_TILE = bitmap
            bitmap
        }
    }.getOrNull()

    private fun fillStrokeInset(): Float = context.dp(1) * 0.5f

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        fill.bounds = bounds
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        highlightPaint.alpha = alpha
        shadePaint.alpha = alpha
        grainPaint.alpha = alpha
        backdropPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
        fill.colorFilter = colorFilter
        highlightPaint.colorFilter = colorFilter
        shadePaint.colorFilter = colorFilter
        grainPaint.colorFilter = colorFilter
        backdropPaint.colorFilter = colorFilter
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT

    override fun getIntrinsicWidth(): Int = fill.intrinsicWidth

    override fun getIntrinsicHeight(): Int = fill.intrinsicHeight

    private companion object {
        /** 噪点瓦片全局共享，只生成一次，靠 REPEAT 平铺到任意尺寸。 */
        var GRAIN_TILE: android.graphics.Bitmap? = null

        /** 与尺寸无关的平铺 shader，全局复用一份即可。 */
        var GRAIN_SHADER: android.graphics.Shader? = null
    }
}

fun glassPanel(context: Context, tint: Int = ThemeSettings.surfaceTint(context)): GlassSurface =
    GlassSurface(context).apply {
        configure(Design.RADIUS_CARD_DP, tint)
    }

/** 带内部光晕描边的强调卡（快捷入口主卡）。 */
fun glassAccentPanel(context: Context, accent: Int): GlassSurface =
    GlassSurface(context).apply {
        configure(
            Design.RADIUS_CARD_DP,
            withAlpha(accent, 46),
            withAlpha(accent, 120),
        )
    }

private fun rippleBackground(
    context: Context,
    content: android.graphics.drawable.Drawable,
    radiusDp: Int = Design.RADIUS_BUTTON_DP,
): RippleDrawable {
    val mask = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = context.dp(radiusDp).toFloat()
        setColor(Color.WHITE)
    }
    return RippleDrawable(
        ColorStateList.valueOf(ThemeSettings.tokens(context).glass.ripple),
        content,
        mask,
    )
}

private fun buttonStates(
    context: Context,
    enabled: android.graphics.drawable.Drawable,
    disabledTint: Int,
): StateListDrawable = StateListDrawable().apply {
    addState(
        intArrayOf(-android.R.attr.state_enabled),
        GlassSurface(context).apply { configure(Design.RADIUS_BUTTON_DP, disabledTint) },
    )
    addState(intArrayOf(), enabled)
}

/** color 传 null 时取当前主题的主文本色。 */
fun TextView.glassText(
    size: Float,
    color: Int? = null,
    bold: Boolean = false,
) {
    textSize = size
    setTextColor(color ?: ThemeSettings.tokens(context).text.primary)
    if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    includeFontPadding = true
    letterSpacing = 0f
}

fun sectionLabel(context: Context, text: String): TextView = TextView(context).apply {
    this.text = text
    glassText(13f, ThemeSettings.tokens(context).text.secondary, true)
    letterSpacing = 0.06f
    setPadding(context.dp(4), context.dp(18), 0, context.dp(8))
}

fun fieldLabel(context: Context, text: String, field: View): TextView = TextView(context).apply {
    if (field.id == View.NO_ID) field.id = View.generateViewId()
    this.text = text
    glassText(12f, ThemeSettings.tokens(context).text.secondary, true)
    labelFor = field.id
    setPadding(context.dp(2), 0, 0, context.dp(6))
}

fun primaryButton(context: Context, text: String, onClick: () -> Unit): Button = Button(context).apply {
    this.text = text
    isAllCaps = false
    textSize = 14f
    val tokens = ThemeSettings.tokens(context)
    val accent = tokens.accent.base
    setTextColor(tokens.text.onAccent)
    setPadding(context.dp(14), 0, context.dp(14), 0)
    minHeight = context.dp(48)
    minWidth = context.dp(0)
    gravity = Gravity.CENTER
    letterSpacing = 0f
    ellipsize = TextUtils.TruncateAt.END
    maxLines = 1
    stateListAnimator = null
    elevation = 0f
    val enabledBackground = GradientDrawable(
        GradientDrawable.Orientation.LEFT_RIGHT,
        intArrayOf(accent, tokens.accent.gradientEnd),
    ).apply { cornerRadius = context.dp(Design.RADIUS_BUTTON_DP).toFloat() }
    background = rippleBackground(
        context,
        buttonStates(context, enabledBackground, tokens.glass.disabledFill),
    )
    setOnClickListener { onClick() }
    pressScale()
}

fun secondaryButton(context: Context, text: String, onClick: () -> Unit): Button = Button(context).apply {
    this.text = text
    isAllCaps = false
    textSize = 13f
    val tokens = ThemeSettings.tokens(context)
    setTextColor(tokens.text.primary)
    setPadding(context.dp(12), 0, context.dp(12), 0)
    minHeight = context.dp(48)
    minWidth = context.dp(0)
    gravity = Gravity.CENTER
    letterSpacing = 0f
    ellipsize = TextUtils.TruncateAt.END
    maxLines = 1
    stateListAnimator = null
    elevation = 0f
    background = rippleBackground(
        context,
        buttonStates(
            context,
            GlassSurface(context).apply {
                configure(Design.RADIUS_BUTTON_DP, tokens.glass.fillSubtle)
            },
            tokens.glass.disabledFill,
        ),
    )
    setOnClickListener { onClick() }
    pressScale()
}

fun dangerButton(context: Context, text: String, onClick: () -> Unit): Button = Button(context).apply {
    this.text = text
    isAllCaps = false
    textSize = 13f
    val tokens = ThemeSettings.tokens(context)
    setTextColor(tokens.status.errorText)
    setPadding(context.dp(12), 0, context.dp(12), 0)
    minHeight = context.dp(48)
    minWidth = context.dp(0)
    gravity = Gravity.CENTER
    letterSpacing = 0f
    ellipsize = TextUtils.TruncateAt.END
    maxLines = 1
    stateListAnimator = null
    elevation = 0f
    background = rippleBackground(
        context,
        buttonStates(
            context,
            GlassSurface(context).apply {
                configure(
                    Design.RADIUS_BUTTON_DP,
                    tokens.status.errorBg,
                    withAlpha(tokens.status.errorText, 96),
                )
            },
            tokens.glass.disabledFill,
        ),
    )
    setOnClickListener { onClick() }
    pressScale()
}

fun glassEditText(context: Context, hint: String, password: Boolean = false): EditText = EditText(context).apply {
    this.hint = hint
    val tokens = ThemeSettings.tokens(context)
    setHintTextColor(tokens.text.hint)
    setTextColor(tokens.text.primary)
    textSize = 14f
    setSingleLine(true)
    setPadding(context.dp(14), 0, context.dp(14), 0)
    minHeight = context.dp(48)
    letterSpacing = 0f
    background = StateListDrawable().apply {
        addState(
            intArrayOf(android.R.attr.state_focused),
            GlassSurface(context).apply {
                configure(
                    Design.RADIUS_FIELD_DP,
                    tokens.glass.fillSubtle,
                    tokens.glass.strokeStrong,
                )
            },
        )
        addState(
            intArrayOf(),
            GlassSurface(context).apply {
                configure(Design.RADIUS_FIELD_DP, tokens.glass.fillSubtle)
            },
        )
    }
    if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
}

fun iconButton(
    context: Context,
    iconResource: Int,
    description: String,
    onClick: () -> Unit,
): ImageButton = ImageButton(context).apply {
    setImageResource(iconResource)
    contentDescription = description
    setColorFilter(ThemeSettings.tokens(context).text.primary)
    scaleType = android.widget.ImageView.ScaleType.CENTER
    setPadding(context.dp(12), context.dp(12), context.dp(12), context.dp(12))
    minimumWidth = context.dp(48)
    minimumHeight = context.dp(48)
    stateListAnimator = null
    elevation = 0f
    background = rippleBackground(
        context,
        GlassSurface(context).apply {
            configure(Design.RADIUS_BUTTON_DP, ThemeSettings.tokens(context).glass.fillSubtle)
        },
    )
    setOnClickListener { onClick() }
    pressScale()
}

/** 开关轨道与滑块使用主题强调色。 */
fun Switch.applyAccentTint() {
    val tokens = ThemeSettings.tokens(context)
    runCatching {
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(tokens.accent.base, tokens.glass.fillSubtle),
        )
        thumbTintList = ColorStateList.valueOf(tokens.glass.thumb)
    }
}

/**
 * 导航岛单项：竖排图标 + 标签。
 * 选中时图标轻微弹跳并切换强调色。
 */
class NavItem(context: Context) : LinearLayout(context) {
    private val iconView: ImageView
    private val labelView: TextView

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        val tokens = ThemeSettings.tokens(context)
        val icon = context.getDrawable(R.drawable.ic_nav_home)?.mutate()
        iconView = ImageView(context).apply {
            setImageDrawable(icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setColorFilter(tokens.text.primary)
        }
        addView(iconView, LayoutParams(context.dp(23), context.dp(23)))
        labelView = TextView(context).apply {
            glassText(10.5f, tokens.text.tertiary)
            setPadding(0, context.dp(3), 0, 0)
            maxLines = 1
        }
        addView(labelView, LayoutParams(-2, -2))
        isClickable = true
    }

    fun bind(label: String, iconResource: Int) {
        labelView.text = label
        iconView.setImageResource(iconResource)
        contentDescription = "打开${label}页"
    }

    fun setSelectedState(selected: Boolean, animated: Boolean = true) {
        isSelected = selected
        val tokens = ThemeSettings.tokens(context)
        labelView.setTextColor(if (selected) tokens.accent.strong else tokens.text.tertiary)
        iconView.setColorFilter(if (selected) tokens.accent.strong else tokens.text.primary)
        if (selected && animated && !Design.isReducedMotion(context)) {
            iconView.animate().cancel()
            iconView.scaleX = 0.72f
            iconView.scaleY = 0.72f
            iconView.animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(Design.DURATION_SLOW_MS + 120L)
                .setInterpolator(Design.SpringInterpolator)
                .start()
        }
    }
}

enum class ActionCardVariant { GRID, ROW }

/**
 * 操作卡：图标 + 标题 + 描述。网格（竖排）与整行（横排）两种形态。
 * accentTint 为卡片注入主题强调色（图标容器与描边随之变化）；
 * chevron 在整行形态尾部追加“→”引导。禁用态通过透明度过渡表达。
 */
class ActionCard(
    context: Context,
    variant: ActionCardVariant,
    accentTint: Int? = null,
    chevron: Boolean = false,
) : LinearLayout(context) {
    private val iconView: ImageView
    private val titleView: TextView
    private val descriptionView: TextView

    init {
        val tokens = ThemeSettings.tokens(context)
        val accent = accentTint ?: tokens.accent.base
        val density = context.resources.displayMetrics.density
        val iconContainer = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            background = GlassSurface(context).apply {
                configure(
                    Design.RADIUS_BUTTON_DP,
                    withAlpha(accent, if (tokens.isLight) 40 else 56),
                )
            }
        }
        iconView = ImageView(context).apply {
            setColorFilter(tokens.text.primary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
        }
        iconContainer.addView(iconView, LayoutParams(context.dp(22), context.dp(22)))

        titleView = TextView(context).apply { glassText(15f, tokens.text.primary, true); maxLines = 1 }
        descriptionView = TextView(context).apply {
            glassText(11.5f, tokens.text.tertiary)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(0f, 1.15f)
        }

        when (variant) {
            ActionCardVariant.GRID -> {
                orientation = VERTICAL
                setPadding(context.dp(16), context.dp(16), context.dp(16), context.dp(16))
                addView(iconContainer, LayoutParams(context.dp(44), context.dp(44)))
                addView(titleView, LayoutParams(-2, -2).apply { topMargin = context.dp(12) })
                addView(descriptionView, LayoutParams(-2, -2).apply { topMargin = context.dp(3) })
            }
            ActionCardVariant.ROW -> {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
                addView(iconContainer, LayoutParams(context.dp(46), context.dp(46)))
                val textColumn = LinearLayout(context).apply { orientation = VERTICAL }
                textColumn.addView(titleView)
                textColumn.addView(descriptionView, LayoutParams(-2, -2).apply { topMargin = context.dp(3) })
                addView(textColumn, LayoutParams(0, -2, 1f).apply { marginStart = context.dp(14) })
                if (chevron) {
                    addView(TextView(context).apply {
                        text = "→"
                        glassText(14f, tokens.text.tertiary, true)
                    }, LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
                }
            }
        }
        background = rippleBackground(
            context,
            GlassSurface(context).apply {
                if (accentTint != null) {
                    configure(
                        Design.RADIUS_CARD_DP,
                        withAlpha(accentTint, if (tokens.isLight) 30 else 36),
                        tokens.glass.strokeStrong,
                    )
                } else {
                    configure(Design.RADIUS_CARD_DP, ThemeSettings.surfaceTint(context))
                }
            },
            Design.RADIUS_CARD_DP,
        )
        minimumHeight = (if (variant == ActionCardVariant.ROW) 76 else 108) * density.toInt()
        isClickable = true
        pressScale(0.985f)
    }

    fun bind(iconResource: Int, title: String, description: String) {
        iconView.setImageResource(iconResource)
        titleView.text = title
        descriptionView.text = description
        descriptionView.visibility = if (description.isBlank()) GONE else VISIBLE
        contentDescription = "$title，$description"
    }

    override fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        super.setEnabled(enabled)
        animate().cancel()
        animate()
            .alpha(if (enabled) 1f else 0.42f)
            .setDuration(Design.DURATION_FAST_MS)
            .start()
    }
}

fun actionCard(
    context: Context,
    variant: ActionCardVariant = ActionCardVariant.GRID,
    accentTint: Int? = null,
    chevron: Boolean = false,
): ActionCard = ActionCard(context, variant, accentTint, chevron)

fun row(context: Context, vararg children: View): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    for (child in children) {
        addView(child, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
        })
    }
}

fun spacer(context: Context, height: Int): Space = Space(context).apply {
    minimumHeight = context.dp(height)
}

/**
 * 限宽容器：横屏、平板或投屏时把内容收在一个可读宽度内。
 *
 * 直接 match_parent 会让一行文字横跨 2560px，阅读距离被拉得很长；
 * 这里不改父布局的 gravity，只把自身测量宽度钳到 maxWidth，配合
 * CENTER_HORIZONTAL 就能自然居中。
 */
class MaxWidthFrameLayout(
    context: Context,
    private val maxWidthDp: Int,
) : FrameLayout(context) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = MeasureSpec.getSize(widthMeasureSpec)
        val limit = context.dp(maxWidthDp)
        val width = if (available in 1 until limit) available else limit
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            heightMeasureSpec,
        )
    }
}

