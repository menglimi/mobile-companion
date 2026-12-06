package com.menglimi.xingyuan

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

data class TimelinePoint(
    val x: Float,
    val y: Float,
    val label: String = "",
    val at: Long = 0L,
    val speed: Float = 0f,
)

/**
 * 一日行程带：横轴为今天的时间。移动以速度柱呈现（一天的脉搏），
 * 停留时段画成带地名的圆角色块，右侧“现在”游标持续呼吸。
 * 隐私友好：只接收归一化前的时间、速度与地名，不含地图数据。
 * 数据更新时速度柱自底向上生长；支持外部高亮某个时刻（地点事件联动）。
 */
class LocationTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(context)
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.glass.strokeRgb, 46)
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRect = RectF()
    private val stayPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stayRect = RectF()
    private val stayLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tokens.canvas.node
        textSize = sp(9.5f)
        textAlign = Paint.Align.CENTER
        setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(120, 0, 0, 0))
    }
    private val hourLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(tokens.text.tertiary, 160)
        textSize = sp(9f)
        textAlign = Paint.Align.CENTER
    }
    private val nowLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.accent.base, 60)
    }
    private val nowDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tokens.accent.strong }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
        color = tokens.status.neutralText
    }
    private val highlightTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tokens.status.neutralText
        textSize = sp(9.5f)
        textAlign = Paint.Align.CENTER
        setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(130, 0, 0, 0))
    }
    private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(tokens.text.tertiary, 150)
        textSize = sp(10.5f)
        textAlign = Paint.Align.CENTER
    }

    private var points: List<TimelinePoint> = emptyList()
    private var drawProgress = 1f
    private var highlightIndex = -1
    private var ripplePhase = 0f
    private var drawAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var clearHighlight: Runnable? = null

    fun setPoints(values: List<TimelinePoint>) {
        val next = values.takeLast(48)
        val changed = next.size != points.size
        points = next
        clearHighlightInternal()
        if (next.isEmpty()) {
            drawProgress = 1f
            stopRipple()
            invalidate()
            return
        }
        if (changed && !Design.isReducedMotion(context)) {
            drawAnimator?.cancel()
            drawProgress = 0f
            drawAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 680L
                interpolator = Design.EnterInterpolator
                addUpdateListener { animation ->
                    drawProgress = animation.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else {
            drawProgress = 1f
        }
        ensureRipple()
        invalidate()
    }

    /** 高亮某个时刻并短暂显示时间与地名；供地点事件联动使用。 */
    fun highlight(index: Int) {
        if (index !in points.indices) return
        highlightIndex = index
        clearHighlightInternal()
        val runnable = Runnable {
            if (highlightIndex == index) {
                highlightIndex = -1
                invalidate()
            }
        }
        clearHighlight = runnable
        postDelayed(runnable, 4200L)
        invalidate()
    }

    private fun clearHighlightInternal() {
        clearHighlight?.let { removeCallbacks(it) }
        clearHighlight = null
    }

    private fun ensureRipple() {
        if (Design.isReducedMotion(context)) return
        if (rippleAnimator == null) {
            rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1800L
                interpolator = android.view.animation.AccelerateDecelerateInterpolator()
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { animation ->
                    ripplePhase = animation.animatedValue as Float
                    invalidate()
                }
            }
        }
        rippleAnimator?.takeIf { !it.isStarted }?.start()
    }

    private fun stopRipple() {
        rippleAnimator?.cancel()
        rippleAnimator = null
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        drawAnimator?.cancel()
        stopRipple()
        clearHighlightInternal()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val left = paddingLeft + dp(8f)
        val right = width - paddingRight - dp(10f)
        val top = paddingTop + dp(6f)
        val bottom = height - paddingBottom - dp(18f)
        val laneWidth = (right - left).coerceAtLeast(dp(40f))
        val axisY = bottom - dp(10f)

        canvas.drawLine(left, axisY, right, axisY, axisPaint)
        if (points.isEmpty()) {
            emptyTextPaint.color = withAlpha(tokens.text.tertiary, 150)
            canvas.drawText("今日尚无轨迹 · 开启共享后开始记录", left + laneWidth / 2f, top + (axisY - top) / 2f, emptyTextPaint)
            return
        }
        val now = System.currentTimeMillis()
        val startTime = points.first().at
        val endTime = maxOf(now, points.last().at).coerceAtLeast(startTime + 60_000L)
        val span = (endTime - startTime).toFloat().coerceAtLeast(1f)
        fun xAt(time: Long): Float = left + ((time - startTime) / span).coerceIn(0f, 1f) * laneWidth

        // 停留色块：同一地点的连续时段，最后一段延伸到“现在”
        var index = 0
        while (index < points.size) {
            val point = points[index]
            if (point.label.isBlank()) {
                index += 1
                continue
            }
            var endIndex = index
            while (endIndex + 1 < points.size && points[endIndex + 1].label == point.label) endIndex += 1
            val blockStart = xAt(point.at)
            val blockEnd = if (endIndex == points.size - 1) xAt(endTime) else xAt(points[endIndex + 1].at)
            val isCurrent = endIndex == points.size - 1
            val blockColor = if (isCurrent) tokens.canvas.plot else tokens.canvas.track
            stayPaint.color = blockColor
            stayRect.set(blockStart, axisY - dp(11f), blockEnd, axisY)
            canvas.drawRoundRect(stayRect, dp(5.5f), dp(5.5f), stayPaint)
            val labelWidth = stayLabelPaint.measureText(point.label)
            if (blockEnd - blockStart > labelWidth + dp(10f)) {
                canvas.drawText(point.label, (blockStart + blockEnd) / 2f, axisY - dp(16f), stayLabelPaint)
            }
            index = endIndex + 1
        }

        // 速度柱：一天的脉搏，走得越快越高越亮
        val maxBarHeight = (axisY - top - dp(22f)).coerceAtLeast(dp(12f))
        for (pointIndex in points.indices) {
            val point = points[pointIndex]
            if (point.at <= 0L) continue
            val ratio = (point.speed / 8f).coerceIn(0f, 1f)
            val barHeight = (dp(3f) + maxBarHeight * ratio) * drawProgress
            if (barHeight <= 0f) continue
            val x = xAt(point.at)
            val mixed = ratio * 0.5f
            barPaint.color = Color.argb(
                (110 + 130 * ratio).toInt(),
                (Color.red(tokens.canvas.plot) + 90 * mixed).toInt(),
                (Color.green(tokens.canvas.plot) + 12 * mixed).toInt(),
                (Color.blue(tokens.canvas.plot) + 16 * mixed).toInt(),
            )
            barRect.set(x - dp(1.5f), axisY - barHeight - dp(2f), x + dp(1.5f), axisY - dp(2f))
            canvas.drawRoundRect(barRect, dp(1.5f), dp(1.5f), barPaint)
        }

        // “现在”游标：竖线 + 呼吸圆点
        val nowX = xAt(now)
        canvas.drawLine(nowX, top + dp(4f), nowX, axisY, nowLinePaint)
        val pulse = if (ripplePhase < 0.5f) ripplePhase * 2f else (1f - ripplePhase) * 2f
        nowDotPaint.alpha = (255 - 140 * pulse).toInt()
        canvas.drawCircle(nowX, top + dp(4f), dp(2.6f) + dp(2.2f) * pulse, nowDotPaint)

        // 时间刻度：起点时刻与“现在”
        hourLabelPaint.color = withAlpha(tokens.text.tertiary, 160)
        canvas.drawText(formatClock(startTime), left, bottom + sp(1f), hourLabelPaint.apply { textAlign = Paint.Align.LEFT })
        canvas.drawText(
            "现在 ${formatClock(now)}",
            right,
            bottom + sp(1f),
            hourLabelPaint.apply { textAlign = Paint.Align.RIGHT },
        )

        // 事件联动高亮：琥珀竖标 + 时刻与地名
        if (highlightIndex in points.indices) {
            val point = points[highlightIndex]
            val x = xAt(point.at)
            canvas.drawLine(x, top, x, axisY, highlightPaint)
            val text = buildString {
                append(formatClock(point.at))
                if (point.label.isNotBlank()) append(" · ${point.label}")
            }
            highlightTextPaint.textAlign = Paint.Align.CENTER
            canvas.drawText(
                text,
                x.coerceIn(left + dp(30f), right - dp(30f)),
                top + dp(2f),
                highlightTextPaint,
            )
        }
    }

    private fun formatClock(time: Long): String =
        java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(time))

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun sp(value: Float): Float = value * resources.displayMetrics.scaledDensity
}
