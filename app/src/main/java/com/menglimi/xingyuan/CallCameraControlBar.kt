package com.menglimi.xingyuan

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import kotlin.math.roundToInt

/**
 * 摄像头控制条：变焦滑块、曝光补偿、手电筒。
 *
 * 只有镜头打开时才出现；设备不支持的能力（没有变焦、不支持曝光补偿、没有闪光灯）
 * 对应分组直接隐藏，不留占位，避免条上出现一排点不动的控件。
 */
internal class CallCameraControlBar(context: Context) : LinearLayout(context) {

    /** 拖动滑块时的目标倍率。 */
    var onZoomRatio: ((Float) -> Unit)? = null
    /** 曝光补偿步进，delta 为 -1 / +1。 */
    var onExposureStep: ((Int) -> Unit)? = null
    /** 手电筒开关目标状态。 */
    var onTorchToggle: ((Boolean) -> Unit)? = null

    private val tokens: ThemeTokens get() = ThemeSettings.tokens(context)

    private val zoomBar = SeekBar(context).apply {
        max = ZOOM_SLIDER_STEPS
        minimumHeight = 0
        progressTintList = ColorStateList.valueOf(ThemeSettings.tokens(context).accent.base)
        thumbTintList = ColorStateList.valueOf(ThemeSettings.tokens(context).accent.strong)
    }
    private val zoomValue = TextView(context).apply { gravity = Gravity.CENTER }
    private val exposureGroup = LinearLayout(context).apply {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val exposureValue = TextView(context).apply { gravity = Gravity.CENTER }
    private val minusButton = stepButton("−")
    private val plusButton = stepButton("+")
    private val torchButton = ImageView(context).apply {
        setImageResource(R.drawable.ic_call_torch)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(context.dp(6), context.dp(6), context.dp(6), context.dp(6))
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(withAlpha(ThemeSettings.tokens(context).glass.strokeRgb, 30))
        }
        isClickable = true
    }

    /** 程序化回写滑块时抑制回调，否则拖动会被自己的回声打断。 */
    private var suppressZoomCallback = false
    private var torchEnabled = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 尺寸刻意压到「左上角一小条」：滑块用固定宽度而不是 weight，
        // 让整条能按内容收窄成 wrap_content，不横跨整屏压住画面。
        setPadding(context.dp(9), context.dp(6), context.dp(9), context.dp(6))
        background = GlassSurface(context).apply {
            configure(Design.RADIUS_SHEET_DP - 2, ThemeSettings.strongSurfaceTint(context))
        }

        zoomValue.glassText(11.5f, ThemeSettings.tokens(context).text.primary, true)
        exposureValue.glassText(11f, ThemeSettings.tokens(context).text.secondary, true)

        addView(zoomBar, LinearLayout.LayoutParams(context.dp(76), context.dp(28)))
        addView(zoomValue, LinearLayout.LayoutParams(context.dp(32), context.dp(28)))
        addView(divider(), LinearLayout.LayoutParams(context.dp(1), context.dp(16)).apply {
            marginStart = context.dp(5)
            marginEnd = context.dp(5)
        })
        exposureGroup.addView(minusButton, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
        exposureGroup.addView(exposureValue, LinearLayout.LayoutParams(context.dp(32), context.dp(28)))
        exposureGroup.addView(plusButton, LinearLayout.LayoutParams(context.dp(24), context.dp(24)))
        addView(exposureGroup, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(28)))
        addView(divider(), LinearLayout.LayoutParams(context.dp(1), context.dp(16)).apply {
            marginStart = context.dp(5)
            marginEnd = context.dp(5)
        })
        addView(torchButton, LinearLayout.LayoutParams(context.dp(26), context.dp(26)))

        zoomBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || suppressZoomCallback) return
                val range = lastRange
                val ratio = range.first + (range.second - range.first) * (progress.toFloat() / ZOOM_SLIDER_STEPS)
                onZoomRatio?.invoke(ratio)
            }
            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
        minusButton.setOnClickListener { onExposureStep?.invoke(-1) }
        plusButton.setOnClickListener { onExposureStep?.invoke(1) }
        torchButton.setOnClickListener { onTorchToggle?.invoke(!torchEnabled) }
    }

    private var lastRange: Pair<Float, Float> = 1f to 1f

    /** 按最新状态整体刷新。调用频率低（状态变更 + 每帧缩放回写），不做增量 diff。 */
    fun render(state: CallCameraState) {
        lastRange = state.minZoomRatio to state.maxZoomRatio
        renderZoom(state)
        renderExposure(state)
        renderTorch(state)
    }

    private fun renderZoom(state: CallCameraState) {
        val visible = state.zoomSupported
        setChildVisible(zoomBar, visible)
        setChildVisible(zoomValue, visible)
        if (!visible) return
        val span = (state.maxZoomRatio - state.minZoomRatio).coerceAtLeast(0.0001f)
        val progress = ((state.zoomRatio - state.minZoomRatio) / span * ZOOM_SLIDER_STEPS)
            .roundToInt()
            .coerceIn(0, ZOOM_SLIDER_STEPS)
        if (zoomBar.progress != progress) {
            suppressZoomCallback = true
            zoomBar.progress = progress
            suppressZoomCallback = false
        }
        zoomValue.text = formatZoom(state.zoomRatio)
    }

    private fun renderExposure(state: CallCameraState) {
        setChildVisible(exposureGroup, state.exposureSupported)
        if (!state.exposureSupported) return
        val ev = state.exposureIndex * state.exposureStep
        exposureValue.text = if (ev == 0f) "0" else (if (ev > 0f) "+" else "−") + formatOneDecimal(kotlin.math.abs(ev))
        val atMin = state.exposureIndex <= state.minExposure
        val atMax = state.exposureIndex >= state.maxExposure
        minusButton.alpha = if (atMin) 0.35f else 1f
        plusButton.alpha = if (atMax) 0.35f else 1f
        minusButton.isEnabled = !atMin
        plusButton.isEnabled = !atMax
    }

    private fun renderTorch(state: CallCameraState) {
        torchEnabled = state.torchEnabled
        setChildVisible(torchButton, state.torchAvailable)
        if (!state.torchAvailable) return
        val tint = if (state.torchEnabled) tokens.accent.strong else tokens.text.secondary
        torchButton.setColorFilter(tint, PorterDuff.Mode.SRC_ATOP)
        (torchButton.background as? GradientDrawable)?.setColor(
            if (state.torchEnabled) withAlpha(tokens.accent.base, 60)
            else withAlpha(tokens.glass.strokeRgb, 30),
        )
        torchButton.contentDescription = if (state.torchEnabled) "关闭手电筒" else "打开手电筒"
    }

    private fun setChildVisible(child: View, visible: Boolean) {
        val target = if (visible) View.VISIBLE else View.GONE
        if (child.visibility != target) child.visibility = target
    }

    private fun divider(): View = View(context).apply {
        setBackgroundColor(withAlpha(tokens.glass.strokeRgb, 44))
    }

    private fun stepButton(label: String): TextView = TextView(context).apply {
        text = label
        glassText(15f, ThemeSettings.tokens(context).text.primary, true)
        gravity = Gravity.CENTER
        isClickable = true
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(withAlpha(ThemeSettings.tokens(context).glass.overlayRgb, 46)),
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(withAlpha(ThemeSettings.tokens(context).glass.strokeRgb, 30))
            },
            null,
        )
    }

    private fun formatOneDecimal(value: Float): String {
        val rounded = (value * 10f).roundToInt()
        return if (rounded % 10 == 0) "${rounded / 10}" else "${rounded / 10}.${rounded % 10}"
    }

    private companion object {
        const val ZOOM_SLIDER_STEPS = 1000
    }
}
