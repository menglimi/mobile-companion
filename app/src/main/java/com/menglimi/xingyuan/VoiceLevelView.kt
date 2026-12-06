package com.menglimi.xingyuan

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * 持续聆听的电平条：四根不同高度的圆角柱随人声起伏。
 *
 * 只是「正在收音」的可见反馈，不做精确 dB 显示。幅度用指数平滑，
 * 避免 120ms 采样带来的跳动；静音时停止逐帧重绘，不常驻占用 GPU。
 */
class VoiceLevelView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ThemeSettings.tokens(context).accent.strong
    }
    private val barWeights = floatArrayOf(0.55f, 1f, 0.78f, 0.42f)
    private var target = 0f
    private var displayed = 0f
    private var animating = false

    init {
        contentDescription = "麦克风音量"
        alpha = 0f
    }

    fun setVisible(visible: Boolean) {
        if (visible) {
            animate().alpha(1f).setDuration(Design.DURATION_FAST_MS).start()
        } else {
            animate().alpha(0f).setDuration(Design.DURATION_FAST_MS).start()
            target = 0f
        }
    }

    /** amplitude 取 MediaRecorder.maxAmplitude（0..32767）。 */
    fun setAmplitude(amplitude: Int) {
        target = (amplitude / 11_000f).coerceIn(0f, 1f)
        if (!animating) {
            animating = true
            postInvalidateOnAnimation()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val width = width.toFloat()
        val height = height.toFloat()
        if (width <= 0f || height <= 0f) return

        val now = SystemClock.uptimeMillis()
        val delta = (target - displayed)
        displayed += delta * 0.45f
        if (abs(target - displayed) < 0.008f) displayed = target

        val gap = context.dp(2).toFloat()
        val barWidth = (width - gap * (barWeights.size - 1)) / barWeights.size
        val maxHeight = height - context.dp(2)
        val phase = now / 150f

        for (index in barWeights.indices) {
            val wobble = 0.74f + 0.26f * sin(phase + index * 1.7f)
            val factor = (displayed * barWeights[index] * wobble).coerceIn(0f, 1f)
            val barHeight = (context.dp(2) + maxHeight * factor).coerceAtLeast(context.dp(2).toFloat())
            val left = index * (barWidth + gap)
            val top = height - barHeight
            val radius = barWidth / 2f
            paint.alpha = (110 + 145 * factor).toInt().coerceIn(0, 255)
            canvas.drawRoundRect(left, top, left + barWidth, height, radius, radius, paint)
        }

        val settle = abs(target - displayed) < 0.008f && displayed <= 0.001f
        if (settle) {
            animating = false
        } else {
            postInvalidateOnAnimation()
        }
    }
}
