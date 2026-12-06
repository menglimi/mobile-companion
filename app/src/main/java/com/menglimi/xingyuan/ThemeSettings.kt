package com.menglimi.xingyuan

import android.content.Context
import android.graphics.Color
import kotlin.math.roundToInt

/** 把一个颜色重新配alpha，常用于把 token 里的实色转成描边或淡染。 */
internal fun withAlpha(color: Int, alpha: Int): Int =
    Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

/** 明暗模式。浅色与深色共用同一套主题风格 key，切换只换这一维。 */
enum class ThemeMode(val key: String) {
    LIGHT("light"),
    DARK("dark"),
    ;

    companion object {
        fun of(key: String?): ThemeMode = when (key) {
            LIGHT.key -> LIGHT
            else -> DARK
        }
    }
}

/**
 * 一套主题风格在某个明暗模式下的完整语义色。
 *
 * 组件只消费语义名（text.primary / glass.fill / status.okBg ...），
 * 不再直接写死色值，这样新增主题或明暗变体只需补数据。
 *
 * 顶部保留了 start / middle / end / accent 四个便捷访问，
 * 兼容早期的背景渐变与强调色读法。
 */
data class ThemeTokens(
    val isLight: Boolean,
    val background: Background,
    val text: Text,
    val glass: Glass,
    val accent: Accent,
    val status: Status,
    val canvas: Canvas,
) {
    data class Background(
        val start: Int,
        val middle: Int,
        val end: Int,
        /** 顶部光泽覆盖层 */
        val sheen: Int,
        /** 面板弹出时压在内容上的蒙层 */
        val scrim: Int,
    )

    data class Text(
        val primary: Int,
        val secondary: Int,
        val tertiary: Int,
        val disabled: Int,
        val hint: Int,
        /** 落在实心强调色块上的文字 */
        val onAccent: Int,
    )

    data class Glass(
        /** 表面基色 RGB（alpha 由玻璃质感强度注入） */
        val fillRgb: Int,
        /** 玻璃渐变尾色（含 alpha） */
        val fillEnd: Int,
        /** 更实的表面：底部面板、菜单、抽屉 */
        val fillStrong: Int,
        /** 更弱的表面：图标按钮、次要容器 */
        val fillSubtle: Int,
        /** 描边基色（不含 alpha），深色下近白提边、浅色下深色收边 */
        val strokeRgb: Int,
        /** 叠加色（不含 alpha）：深色下加白、浅色下加暗，用于分隔线与高光 */
        val overlayRgb: Int,
        val stroke: Int,
        val strokeStrong: Int,
        /** 顶部内高光 */
        val highlight: Int,
        /** 开关滑块：深色底上近白，浅色底上纯白 */
        val thumb: Int,
        val disabledFill: Int,
        val ripple: Int,
    )

    data class Accent(
        /** 填充块、大色块 */
        val base: Int,
        /** 文字与图标：浅色下比 base 更深，保证对比度 */
        val strong: Int,
        /** 淡染：高亮段落、选中底色 */
        val soft: Int,
        /** 实心强调按钮的渐变尾色 */
        val gradientEnd: Int,
    )

    data class Status(
        val okBg: Int,
        val okText: Int,
        val busyBg: Int,
        val busyText: Int,
        val errorBg: Int,
        val errorText: Int,
        val neutralBg: Int,
        val neutralText: Int,
    )

    /** 自绘 View（位置雷达、时间线）用的线条与扫描色。 */
    data class Canvas(
        val grid: Int,
        val ring: Int,
        val sweep: Int,
        val track: Int,
        val node: Int,
        val plot: Int,
    )

    // 兼容既有读法
    val start: Int get() = background.start
    val middle: Int get() = background.middle
    val end: Int get() = background.end
}

object ThemeSettings {
    private const val PREFS = "companion_theme"
    private const val KEY_STYLE = "style"
    private const val KEY_MODE = "mode"
    private const val KEY_GLASS = "glass_strength"
    private const val KEY_BACKGROUND_LIGHT = "background_uri_light"
    private const val KEY_BACKGROUND_DARK = "background_uri_dark"

    /** 已经配有浅色变体的风格；其余风格在浅色模式下自动降级为深色。 */
    private val LIGHT_CAPABLE = setOf("aurora", "ocean", "rose", "forest")

    val STYLE_KEYS = listOf("aurora", "ocean", "rose", "sunset", "forest", "lilac", "silver")
    val STYLE_LABELS = listOf("极光薄荷", "深海蓝", "暮色玫瑰", "日落珊瑚", "森林青绿", "雾紫丁香", "月光银灰")

    fun style(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).stringCompat(KEY_STYLE, "aurora")

    fun saveStyle(context: Context, value: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_STYLE, value).apply()
    }

    fun mode(context: Context): ThemeMode =
        ThemeMode.of(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).stringCompat(KEY_MODE, ThemeMode.DARK.key))

    fun saveMode(context: Context, value: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, value.key).apply()
    }

    /** 该风格是否提供浅色变体。 */
    fun supportsLightMode(style: String): Boolean = style in LIGHT_CAPABLE

    /**
     * 实际生效的模式：风格不支持浅色时降级为深色。
     * UI 用这个来提示用户「该主题暂只有深色」。
     */
    fun effectiveMode(context: Context): ThemeMode {
        val requested = mode(context)
        return if (requested == ThemeMode.LIGHT && !supportsLightMode(style(context))) ThemeMode.DARK else requested
    }

    fun isLight(context: Context): Boolean = effectiveMode(context) == ThemeMode.LIGHT

    fun glassStrength(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).intCompat(KEY_GLASS, 52).coerceIn(28, 82)

    fun saveGlassStrength(context: Context, value: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_GLASS, value.coerceIn(28, 82)).apply()
    }

    /** Return the user-selected background URI for a specific appearance mode. */
    fun backgroundUri(context: Context, mode: ThemeMode = effectiveMode(context)): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).stringCompat(
            if (mode == ThemeMode.LIGHT) KEY_BACKGROUND_LIGHT else KEY_BACKGROUND_DARK,
            "",
        )

    fun saveBackgroundUri(context: Context, mode: ThemeMode, uri: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(
            if (mode == ThemeMode.LIGHT) KEY_BACKGROUND_LIGHT else KEY_BACKGROUND_DARK,
            uri,
        ).apply()
    }

    fun clearBackgroundUri(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(
            if (mode == ThemeMode.LIGHT) KEY_BACKGROUND_LIGHT else KEY_BACKGROUND_DARK,
        ).apply()
    }

    fun hasCustomBackground(context: Context, mode: ThemeMode): Boolean =
        backgroundUri(context, mode).isNotBlank()

    /** 当前风格的当前模式色板。 */
    fun tokens(context: Context): ThemeTokens = tokensOf(style(context), effectiveMode(context))

    /** 兼容旧读法。 */
    fun palette(context: Context): ThemeTokens = tokens(context)

    /** 按风格 + 模式取色板，供主题面板在未保存时预览。风格不支持浅色时自动降级。 */
    fun tokensOf(style: String, mode: ThemeMode): ThemeTokens {
        val resolved = if (mode == ThemeMode.LIGHT && !supportsLightMode(style)) ThemeMode.DARK else mode
        return if (resolved == ThemeMode.LIGHT) LIGHT_PALETTES[style] ?: LIGHT_PALETTES.getValue("aurora")
        else DARK_PALETTES[style] ?: DARK_PALETTES.getValue("aurora")
    }

    fun paletteOf(style: String): ThemeTokens = tokensOf(style, ThemeMode.DARK)

    /**
     * 玻璃表面底色：深色用强调色染色，浅色用近白微染。
     * alpha 由「玻璃质感」强度驱动，浅色整体更实一些，
     * 否则白底上会透出背景导致层次消失。
     */
    fun surfaceTint(context: Context): Int {
        val tokens = tokens(context)
        val strength = glassStrength(context)
        return if (tokens.isLight) {
            val alpha = (72 + (strength - 28) * 26 / 54).coerceIn(72, 98)
            Color.argb(
                alpha,
                Color.red(tokens.glass.fillRgb),
                Color.green(tokens.glass.fillRgb),
                Color.blue(tokens.glass.fillRgb),
            )
        } else {
            Color.argb(
                strength,
                Color.red(tokens.accent.base),
                Color.green(tokens.accent.base),
                Color.blue(tokens.accent.base),
            )
        }
    }

    /**
     * 大面积玻璃面板（底部面板、弹层、通话页控制坞）的填充色。
     *
     * 在 fillStrong 基础上按「玻璃质感」强度缩放 alpha：强度低更透、强度高更实。
     * 直接用 tokens.glass.fillStrong 的话，滑块对这些最显眼的面板完全无效，
     * 拖动时只有 glassPanel 系列的小卡片在变，观感是割裂的。
     */
    fun strongSurfaceTint(context: Context): Int {
        val tokens = tokens(context)
        val strength = glassStrength(context)
        val base = tokens.glass.fillStrong
        val scale = 0.60f + (strength - 28) * 0.40f / 54f
        val alpha = (Color.alpha(base) * scale).roundToInt().coerceIn(0, 255)
        return Color.argb(alpha, Color.red(base), Color.green(base), Color.blue(base))
    }

    // ------------------------------------------------------------------
    // 配色定义
    // ------------------------------------------------------------------

    private fun rgb(r: Int, g: Int, b: Int): Int = Color.rgb(r, g, b)

    private fun mix(from: Int, to: Int, ratio: Float): Int = Color.rgb(
        (Color.red(from) * (1f - ratio) + Color.red(to) * ratio).roundToInt().coerceIn(0, 255),
        (Color.green(from) * (1f - ratio) + Color.green(to) * ratio).roundToInt().coerceIn(0, 255),
        (Color.blue(from) * (1f - ratio) + Color.blue(to) * ratio).roundToInt().coerceIn(0, 255),
    )

    private fun lighten(color: Int, amount: Int): Int = Color.rgb(
        (Color.red(color) + amount).coerceAtMost(255),
        (Color.green(color) + amount).coerceAtMost(255),
        (Color.blue(color) + amount).coerceAtMost(255),
    )

    /** 深色底版：冷调渐变 + 高亮强调色 + 白色描边提边。 */
    private fun darkTokens(
        bgStart: Int,
        bgMiddle: Int,
        bgEnd: Int,
        accent: Int,
    ): ThemeTokens {
        val muted = rgb(163, 181, 193)
        return ThemeTokens(
            isLight = false,
            background = ThemeTokens.Background(
                start = bgStart,
                middle = bgMiddle,
                end = bgEnd,
                sheen = withAlpha(accent, 28),
                scrim = Color.argb(150, 6, 12, 14),
            ),
            text = ThemeTokens.Text(
                primary = rgb(232, 244, 247),
                secondary = muted,
                tertiary = Color.argb(200, 163, 181, 193),
                disabled = Color.argb(110, 163, 181, 193),
                hint = rgb(178, 199, 203),
                onAccent = rgb(12, 25, 29),
            ),
            glass = ThemeTokens.Glass(
                fillRgb = accent,
                // 尾色比首色更透，形成自上而下的通透渐变
                fillEnd = Color.argb(36, 184, 205, 223),
                // 大面积面板也不能接近实心，否则背后光斑完全透不出来，玻璃感为零
                fillStrong = Color.argb(168, 9, 22, 26),
                fillSubtle = Color.argb(34, 222, 250, 248),
                stroke = Color.argb(85, 234, 255, 252),
                strokeStrong = withAlpha(accent, 210),
                strokeRgb = rgb(234, 255, 252),
                overlayRgb = Color.WHITE,
                highlight = Color.argb(72, 255, 255, 255),
                thumb = rgb(235, 248, 246),
                disabledFill = Color.argb(42, 139, 160, 157),
                ripple = Color.argb(58, 255, 255, 255),
            ),
            accent = ThemeTokens.Accent(
                base = accent,
                strong = accent,
                soft = withAlpha(accent, 46),
                gradientEnd = mix(accent, Color.WHITE, 0.55f),
            ),
            status = ThemeTokens.Status(
                okBg = withAlpha(accent, 40),
                okText = lighten(accent, 40),
                busyBg = Color.argb(46, 120, 190, 225),
                busyText = rgb(178, 224, 245),
                errorBg = Color.argb(48, 235, 120, 130),
                errorText = rgb(255, 205, 209),
                neutralBg = Color.argb(44, 239, 196, 94),
                neutralText = rgb(255, 224, 158),
            ),
            canvas = ThemeTokens.Canvas(
                grid = Color.argb(38, 163, 181, 193),
                ring = withAlpha(accent, 80),
                sweep = accent,
                track = Color.argb(56, 163, 181, 193),
                node = accent,
                plot = accent,
            ),
        )
    }

    /**
     * 浅色底版：近白玻璃 + 深色收边 + 大扩散柔阴影，
     * 强调色统一降到 strong 以保证白底对比度。
     */
    private fun lightTokens(
        bgStart: Int,
        bgMiddle: Int,
        bgEnd: Int,
        accent: Int,
        accentStrong: Int,
        textPrimary: Int,
        textSecondary: Int,
    ): ThemeTokens {
        // 玻璃面 = 75% 白 + 25% 主题中间色，让每套主题的玻璃带上自己的色偏
        val fillRgb = mix(rgb(255, 255, 255), bgMiddle, 0.25f)
        return ThemeTokens(
            isLight = true,
            background = ThemeTokens.Background(
                start = bgStart,
                middle = bgMiddle,
                end = bgEnd,
                sheen = withAlpha(accent, 26),
                scrim = Color.argb(132, 246, 248, 247),
            ),
            text = ThemeTokens.Text(
                primary = textPrimary,
                secondary = textSecondary,
                tertiary = withAlpha(textSecondary, 210),
                disabled = withAlpha(textSecondary, 105),
                hint = withAlpha(textSecondary, 155),
                onAccent = Color.WHITE,
            ),
            glass = ThemeTokens.Glass(
                fillRgb = fillRgb,
                // 浅色下靠「上沿更白 + 下沿压灰」造立体，而不是靠白色高光
                fillEnd = Color.argb(176, 244, 248, 246),
                fillStrong = Color.argb(212, 255, 255, 255),
                fillSubtle = Color.argb(120, 255, 255, 255),
                stroke = withAlpha(textPrimary, 24),
                strokeStrong = withAlpha(accentStrong, 130),
                strokeRgb = textPrimary,
                overlayRgb = textPrimary,
                highlight = Color.argb(200, 255, 255, 255),
                thumb = Color.WHITE,
                disabledFill = withAlpha(textSecondary, 34),
                ripple = withAlpha(accentStrong, 40),
            ),
            accent = ThemeTokens.Accent(
                base = accent,
                strong = accentStrong,
                soft = withAlpha(accent, 36),
                gradientEnd = mix(accent, Color.WHITE, 0.28f),
            ),
            status = ThemeTokens.Status(
                okBg = withAlpha(accent, 34),
                okText = accentStrong,
                busyBg = Color.argb(34, 28, 110, 150),
                busyText = rgb(27, 94, 130),
                errorBg = Color.argb(32, 190, 70, 80),
                errorText = rgb(176, 48, 60),
                neutralBg = Color.argb(38, 180, 130, 40),
                neutralText = rgb(138, 90, 16),
            ),
            canvas = ThemeTokens.Canvas(
                grid = withAlpha(textSecondary, 46),
                ring = withAlpha(accentStrong, 78),
                sweep = accent,
                track = withAlpha(textSecondary, 42),
                node = accentStrong,
                plot = accent,
            ),
        )
    }

    private val DARK_PALETTES: Map<String, ThemeTokens> = mapOf(
        "aurora" to darkTokens(
            rgb(11, 19, 22), rgb(20, 47, 42), rgb(40, 34, 39),
            rgb(139, 227, 209),
        ),
        "ocean" to darkTokens(
            rgb(8, 19, 31), rgb(17, 48, 69), rgb(30, 36, 67),
            rgb(119, 202, 245),
        ),
        "rose" to darkTokens(
            rgb(27, 14, 25), rgb(62, 29, 52), rgb(43, 35, 62),
            rgb(245, 166, 203),
        ),
        "sunset" to darkTokens(
            rgb(36, 19, 22), rgb(91, 45, 47), rgb(57, 43, 69),
            rgb(255, 191, 126),
        ),
        "forest" to darkTokens(
            rgb(10, 27, 22), rgb(20, 63, 46), rgb(25, 49, 56),
            rgb(154, 230, 159),
        ),
        "lilac" to darkTokens(
            rgb(25, 22, 43), rgb(56, 42, 83), rgb(42, 58, 88),
            rgb(203, 183, 255),
        ),
        "silver" to darkTokens(
            rgb(23, 29, 35), rgb(56, 69, 79), rgb(38, 49, 60),
            rgb(201, 221, 229),
        ),
    )

    private val LIGHT_PALETTES: Map<String, ThemeTokens> = mapOf(
        // 极光薄荷 · 晨雾：青转紫的浅雾底，强调色落到深薄荷
        "aurora" to lightTokens(
            bgStart = rgb(242, 246, 244),
            bgMiddle = rgb(228, 240, 236),
            bgEnd = rgb(237, 234, 242),
            accent = rgb(30, 140, 116),
            accentStrong = rgb(18, 112, 92),
            textPrimary = rgb(30, 42, 38),
            textSecondary = rgb(94, 110, 104),
        ),
        // 深海蓝 · 晴海：冷蓝灰底，强调色落到深湖蓝
        "ocean" to lightTokens(
            bgStart = rgb(241, 245, 248),
            bgMiddle = rgb(226, 237, 244),
            bgEnd = rgb(232, 234, 244),
            accent = rgb(28, 106, 148),
            accentStrong = rgb(20, 87, 126),
            textPrimary = rgb(28, 40, 52),
            textSecondary = rgb(94, 110, 122),
        ),
        // 暮色玫瑰 · 晨樱：粉紫雾底，强调色落到深玫瑰
        "rose" to lightTokens(
            bgStart = rgb(248, 242, 245),
            bgMiddle = rgb(245, 228, 236),
            bgEnd = rgb(235, 230, 242),
            accent = rgb(178, 86, 127),
            accentStrong = rgb(148, 70, 106),
            textPrimary = rgb(46, 34, 42),
            textSecondary = rgb(114, 98, 108),
        ),
        // 森林青绿 · 新叶：青绿雾底，强调色落到深林绿
        "forest" to lightTokens(
            bgStart = rgb(242, 246, 242),
            bgMiddle = rgb(227, 240, 230),
            bgEnd = rgb(229, 237, 234),
            accent = rgb(46, 125, 79),
            accentStrong = rgb(31, 100, 60),
            textPrimary = rgb(28, 42, 34),
            textSecondary = rgb(98, 112, 102),
        ),
    )
}

/** 便捷访问：context.tokens */
val Context.tokens: ThemeTokens get() = ThemeSettings.tokens(this)
