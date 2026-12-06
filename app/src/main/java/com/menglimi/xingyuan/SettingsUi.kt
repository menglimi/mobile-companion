package com.menglimi.xingyuan

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 设置页的排版原子：组标题 / 卡片 / 行。
 *
 * 深色与浅色共用同一套结构，颜色全部走语义 token，
 * 因此换主题不需要重排版。
 */

/** 组标题：弱化到 11px，只做分组提示，不承载操作。 */
fun settingsGroupLabel(context: Context, text: String): TextView = TextView(context).apply {
    this.text = text
    val tokens = ThemeSettings.tokens(context)
    glassText(11f, tokens.text.tertiary, true)
    letterSpacing = 0.1f
    setPadding(context.dp(4), context.dp(18), 0, context.dp(7))
}

/** 设置卡片：玻璃面 + 6dp 内边距，行与行之间靠留白分隔，不画分隔线。 */
fun settingsCard(context: Context): LinearLayout = LinearLayout(context).apply {
    orientation = LinearLayout.VERTICAL
    setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
    background = GlassSurface(context).apply {
        configure(Design.RADIUS_CARD_DP, ThemeSettings.tokens(context).glass.fillSubtle)
    }
}

/**
 * 统一设置行：图标 + 标题 + 副标题 + 右侧（值 / 控件 / 箭头）。
 *
 * 有副标题时行高放宽到 58dp，状态直接写在标题下方，
 * 不用点进去才知道开关是开是关。
 */
fun settingsRow(
    context: Context,
    title: String,
    subtitle: String = "",
    /** 需要动态更新副标题时传这个（如开关的状态说明），优先于 subtitle。 */
    subtitleView: TextView? = null,
    value: String = "",
    iconResource: Int? = null,
    iconTint: Int? = null,
    chevron: Boolean = true,
    danger: Boolean = false,
    control: View? = null,
    leading: View? = null,
    onClick: (() -> Unit)? = null,
): LinearLayout {
    val tokens = ThemeSettings.tokens(context)
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
        minimumHeight = context.dp(if (subtitle.isBlank() && subtitleView == null) 52 else 58)
        background = settingsRowBackground(context)
    }

    if (leading != null) {
        row.addView(leading, LinearLayout.LayoutParams(context.dp(28), context.dp(28)))
    } else if (iconResource != null) {
        val tint = iconTint ?: tokens.accent.strong
        val badge = GradientDrawable().apply {
            cornerRadius = context.dp(9).toFloat()
            setColor(withAlpha(tint, if (tokens.isLight) 42 else 48))
        }
        val holder = FrameLayout(context).apply { background = badge }
        holder.addView(
            ImageView(context).apply {
                setImageResource(iconResource)
                setColorFilter(tint)
                contentDescription = null
            },
            FrameLayout.LayoutParams(context.dp(18), context.dp(18), Gravity.CENTER),
        )
        row.addView(holder, LinearLayout.LayoutParams(context.dp(28), context.dp(28)))
    }

    val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    column.addView(TextView(context).apply {
        this.text = title
        glassText(14.5f, if (danger) tokens.status.errorText else tokens.text.primary, danger)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    })
    val resolvedSubtitle = subtitleView ?: subtitle.takeIf { it.isNotBlank() }?.let { text ->
        TextView(context).apply {
            this.text = text
            glassText(10.5f, tokens.text.tertiary)
            maxLines = 2
            setLineSpacing(0f, 1.15f)
            setPadding(0, context.dp(2), 0, 0)
        }
    }
    if (resolvedSubtitle != null) column.addView(resolvedSubtitle)
    val hasLeading = leading != null || iconResource != null
    row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply {
        marginStart = if (hasLeading) context.dp(12) else 0
    })

    if (value.isNotBlank()) {
        row.addView(TextView(context).apply {
            this.text = value
            glassText(12.5f, tokens.text.secondary)
            maxLines = 1
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(8) })
    }

    control?.let { view ->
        row.addView(view, LinearLayout.LayoutParams(-2, -2).apply { marginStart = context.dp(10) })
    }

    if (chevron) {
        row.addView(TextView(context).apply {
            text = "›"
            glassText(20f, withAlpha(tokens.text.secondary, 160))
            setPadding(context.dp(6), 0, 0, 0)
        })
    }

    if (onClick != null) {
        row.isClickable = true
        row.setOnClickListener { onClick() }
        row.pressScale(0.985f)
    }
    return row
}

/** 行的水波纹背景，圆角内裁剪。 */
fun settingsRowBackground(context: Context): RippleDrawable {
    val shape = GradientDrawable().apply {
        cornerRadius = context.dp(12).toFloat()
        setColor(Color.TRANSPARENT)
    }
    return RippleDrawable(
        ColorStateList.valueOf(ThemeSettings.tokens(context).glass.ripple),
        shape,
        shape,
    )
}
