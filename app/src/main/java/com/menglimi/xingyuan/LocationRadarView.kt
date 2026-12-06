package com.menglimi.xingyuan

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin

/** 方位角（正北为 0，顺时针，单位度）。雷达与附近地点列表共用。 */
fun bearingDegrees(fromLat: Double, fromLon: Double, toLat: Double, toLon: Double): Float {
    val phi1 = Math.toRadians(fromLat)
    val phi2 = Math.toRadians(toLat)
    val deltaLambda = Math.toRadians(toLon - fromLon)
    val y = sin(deltaLambda) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(deltaLambda)
    val theta = Math.toDegrees(atan2(y, x))
    return ((theta + 360.0) % 360.0).toFloat()
}

/**
 * 陪伴雷达：以使用者为中心，本地绘制已保存地点的方位与距离。
 * 不加载任何地图数据；精度圈、扫描波与涟漪均为纯本地绘制。
 * 扫描波转速随移动速度加快，上报成功时中心闪出确认脉冲。
 */
class LocationRadarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(context)

    data class RadarPlace(
        val id: String,
        val name: String,
        val latitude: Double,
        val longitude: Double,
    )

    private data class Blip(
        val place: RadarPlace,
        val bearing: Float,
        val distanceMeters: Double,
        val active: Boolean,
    )

    private var snapshot: LocationSnapshot? = null
    private var blips: List<Blip> = emptyList()
    private var anyMatched = false
    private var scaleMaxMeters = 800.0

    private val accent = tokens.accent.strong
    private val amber = tokens.status.neutralText

    private val discFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(tokens.canvas.ring, 22) }
    private val ringLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.glass.strokeRgb, 48)
    }
    private val ringLineFaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.glass.strokeRgb, 24)
    }
    private val crosshair = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.glass.strokeRgb, 16)
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = withAlpha(tokens.glass.strokeRgb, 60)
    }
    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tokens.canvas.grid
        textSize = sp(9f)
        textAlign = Paint.Align.CENTER
    }
    private val scaleLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(tokens.text.tertiary, 120)
        textSize = sp(8.5f)
        textAlign = Paint.Align.CENTER
    }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val accuracyLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
        color = withAlpha(tokens.accent.base, 70)
    }
    private val accuracyFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(tokens.accent.base, 14)
    }
    private val selfPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tokens.canvas.node }
    private val selfHalo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
        color = accent
    }
    private val pulseRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val blipPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blipGlow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blipRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.2f)
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.4f)
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = tokens.canvas.node
        textSize = sp(10f)
        setShadowLayer(dp(3f), 0f, dp(1f), Color.argb(130, 0, 0, 0))
    }
    private val emptyTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = withAlpha(tokens.text.tertiary, 150)
        textSize = sp(10.5f)
        textAlign = Paint.Align.CENTER
    }

    private var beamAngle = 0f
    private var pulsePhase = 0f
    private var flashPhase = -1f
    private var accuracyRadiusPx = -1f
    private var beamShader: SweepGradient? = null
    private var shaderRadius = -1f
    private var shaderSweepColor = 0
    private var beamAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null
    private var flashAnimator: ValueAnimator? = null

    fun update(
        value: LocationSnapshot?,
        radarPlaces: List<RadarPlace>,
        activePlaceId: String,
        matched: Boolean,
    ) {
        snapshot = value
        anyMatched = matched
        blips = if (value == null) emptyList() else radarPlaces.mapNotNull { place ->
            val distance = haversineMeters(value.latitude, value.longitude, place.latitude, place.longitude)
            Blip(
                place = place,
                bearing = bearingDegrees(value.latitude, value.longitude, place.latitude, place.longitude),
                distanceMeters = distance,
                active = place.id == activePlaceId,
            )
        }
        val farthest = blips.maxOfOrNull { it.distanceMeters } ?: 0.0
        // 最远地点落在约 0.88R 处，留出标签与描边余量。
        scaleMaxMeters = (farthest / 0.88).coerceAtLeast(400.0)
        syncAnimators()
        invalidate()
    }

    /** 上报成功的一次性确认脉冲；减弱动效时静默忽略。 */
    fun flashUpload() {
        if (Design.isReducedMotion(context)) return
        flashAnimator?.cancel()
        flashPhase = 0f
        flashAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 680L
            interpolator = DecelerateInterpolator()
            addUpdateListener { animation ->
                flashPhase = animation.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.Animator.AnimatorListener {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    flashPhase = -1f
                    invalidate()
                }

                override fun onAnimationCancel(animation: android.animation.Animator) {}
                override fun onAnimationRepeat(animation: android.animation.Animator) {}
                override fun onAnimationStart(animation: android.animation.Animator) {}
            })
            start()
        }
    }

    private fun syncAnimators() {
        if (Design.isReducedMotion(context) || !isAttachedToWindow) {
            stopAnimators()
            return
        }
        // 移动越快扫描越急促：静止 7s/圈，快步以上约 2.6s/圈。
        val speed = snapshot?.speedMetersPerSecond ?: 0f
        val period = (7000L - 4400L * (speed / 8f).coerceIn(0f, 1f)).toLong()
        if (beamAnimator == null) {
            beamAnimator = ValueAnimator.ofFloat(0f, 360f).apply {
                interpolator = LinearInterpolator()
                repeatCount = ValueAnimator.INFINITE
                addUpdateListener { animation ->
                    beamAngle = animation.animatedValue as Float
                    invalidate()
                }
            }
        }
        beamAnimator?.apply {
            setDuration(period)
            if (!isStarted) start()
        }
        if (pulseAnimator == null) {
            pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2200L
                interpolator = AccelerateDecelerateInterpolator()
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener { animation ->
                    pulsePhase = animation.animatedValue as Float
                    invalidate()
                }
            }
        }
        pulseAnimator?.takeIf { !it.isStarted }?.start()
    }

    private fun stopAnimators() {
        beamAnimator?.cancel()
        pulseAnimator?.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimators()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopAnimators()
        flashAnimator?.cancel()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val radius = (minOf(width, height) / 2f - dp(16f)).coerceAtLeast(dp(40f))

        // 底盘与刻度
        canvas.drawCircle(cx, cy, radius, discFill)
        canvas.drawCircle(cx, cy, radius, ringLine)
        canvas.drawCircle(cx, cy, radius - dp(7f), ringLineFaint)
        canvas.drawCircle(cx, cy, radius * 0.66f, ringLineFaint)
        canvas.drawCircle(cx, cy, radius * 0.33f, ringLineFaint)
        canvas.drawLine(cx - radius, cy, cx + radius, cy, crosshair)
        canvas.drawLine(cx, cy - radius, cx, cy + radius, crosshair)
        for (tick in 0 until 24) {
            val angle = Math.toRadians((tick * 15).toDouble())
            val startX = cx + (radius - dp(3f)) * sin(angle).toFloat()
            val startY = cy - (radius - dp(3f)) * cos(angle).toFloat()
            val endX = cx + radius * sin(angle).toFloat()
            val endY = cy - radius * cos(angle).toFloat()
            canvas.drawLine(startX, startY, endX, endY, tickPaint)
        }
        drawCardinal(canvas, cx, cy, radius, "北", 0f)
        drawCardinal(canvas, cx, cy, radius, "东", 90f)
        drawCardinal(canvas, cx, cy, radius, "南", 180f)
        drawCardinal(canvas, cx, cy, radius, "西", 270f)
        canvas.drawText(formatDistance(scaleMaxMeters), cx, cy + radius - sp(6f), scaleLabelPaint)

        // 扫描波：彗尾渐变随 beamAngle 旋转。
        // 扫描色读 canvas.sweep 而不是强调色，换风格时才能独立于强调色变化；
        // 缓存 key 必须带上颜色，否则换主题后 shader 不重建，扫描色会停在旧值。
        val sweepColor = tokens.canvas.sweep
        if (shaderRadius != radius || shaderSweepColor != sweepColor || beamShader == null) {
            shaderRadius = radius
            shaderSweepColor = sweepColor
            beamShader = SweepGradient(
                cx, cy,
                intArrayOf(withAlpha(sweepColor, 0), withAlpha(sweepColor, 0), withAlpha(sweepColor, 88)),
                floatArrayOf(0f, 0.68f, 1f),
            )
        }
        beamPaint.shader = beamShader
        canvas.save()
        canvas.rotate(beamAngle, cx, cy)
        canvas.drawCircle(cx, cy, radius - dp(2f), beamPaint)
        canvas.restore()

        val value = snapshot
        if (value == null) {
            selfPaint.color = tokens.canvas.track
            canvas.drawCircle(cx, cy, dp(4f), selfPaint)
            emptyTextPaint.color = withAlpha(tokens.text.tertiary, 150)
            canvas.drawText("等待定位信号", cx, cy + dp(22f), emptyTextPaint)
            return
        }

        // 精度圈：平滑逼近目标半径，定位越准圈越紧
        val targetAccuracy = radiusFor(value.accuracyMeters.toDouble(), radius).coerceAtLeast(dp(14f))
        if (accuracyRadiusPx < 0f || Design.isReducedMotion(context)) {
            accuracyRadiusPx = targetAccuracy
        } else {
            accuracyRadiusPx += (targetAccuracy - accuracyRadiusPx) * 0.18f
        }
        if (value.accuracyMeters > 0f) {
            canvas.drawCircle(cx, cy, accuracyRadiusPx, accuracyFill)
            canvas.drawCircle(cx, cy, accuracyRadiusPx, accuracyLine)
        }

        // 地点光点：扫描波扫过时增亮，当前地点琥珀色并泛涟漪
        for (blip in blips) {
            val r = radiusFor(blip.distanceMeters, radius)
            val angle = Math.toRadians(blip.bearing.toDouble())
            val x = cx + r * sin(angle).toFloat()
            val y = cy - r * cos(angle).toFloat()
            val color = if (blip.active) amber else accent
            val angularDelta = angularDistance(beamAngle, blip.bearing)
            val boost = smoothstep(1f - (angularDelta / 32f).coerceIn(0f, 1f))
            blipGlow.color = Color.argb((66 + 120 * boost).toInt(), Color.red(color), Color.green(color), Color.blue(color))
            canvas.drawCircle(x, y, dp(7f) + dp(5f) * boost, blipGlow)
            if (blip.active) {
                blipRing.color = color
                canvas.drawCircle(x, y, dp(6.5f), blipRing)
                if (anyMatched) {
                    ripplePaint.color = Color.argb((170 * (1f - triangle(pulsePhase))).toInt(), Color.red(amber), Color.green(amber), Color.blue(amber))
                    canvas.drawCircle(x, y, dp(8f) + dp(14f) * triangle(pulsePhase), ripplePaint)
                }
            }
            blipPaint.color = color
            canvas.drawCircle(x, y, dp(3.2f), blipPaint)
            labelPaint.color = withAlpha(tokens.canvas.node, (190 + 50 * boost).toInt())
            labelPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(blip.place.name.take(4), x + dp(10f), y + sp(3.5f), labelPaint)
        }

        // 自我标记 + 呼吸脉冲
        val pulse = triangle(pulsePhase)
        pulseRing.color = withAlpha(tokens.accent.base, (140 * (1f - pulse)).toInt())
        canvas.drawCircle(cx, cy, dp(9f) + dp(9f) * pulse, pulseRing)
        selfPaint.color = tokens.canvas.node
        canvas.drawCircle(cx, cy, dp(4.2f), selfPaint)
        selfHalo.color = accent
        canvas.drawCircle(cx, cy, dp(8f), selfHalo)

        // 上报确认脉冲
        if (flashPhase in 0f..1f) {
            flashPaint.color = withAlpha(tokens.canvas.node, (150 * (1f - flashPhase)).toInt())
            canvas.drawCircle(cx, cy, dp(8f) + (radius * 0.9f - dp(8f)) * flashPhase, flashPaint)
        }
    }

    private fun drawCardinal(canvas: Canvas, cx: Float, cy: Float, radius: Float, label: String, bearing: Float) {
        val angle = Math.toRadians(bearing.toDouble())
        val x = cx + (radius - dp(16f)) * sin(angle).toFloat()
        val y = cy - (radius - dp(16f)) * cos(angle).toFloat()
        canvas.drawText(label, x, y + sp(3f), cardinalPaint)
    }

    /** 对数距离映射：近处细节多，远处压缩，最远处不越过外环。 */
    private fun radiusFor(distanceMeters: Double, radius: Float): Float {
        if (distanceMeters <= 0.0) return dp(8f)
        val scale = ln(1.0 + distanceMeters / 40.0) / ln(1.0 + scaleMaxMeters / 40.0)
        return (radius * scale.toDouble()).toFloat().coerceIn(dp(8f), radius * 0.94f)
    }

    private fun angularDistance(a: Float, b: Float): Float {
        val delta = kotlin.math.abs(a - b) % 360f
        return if (delta > 180f) 360f - delta else delta
    }

    private fun smoothstep(value: Float): Float = value * value * (3f - 2f * value)

    private fun triangle(phase: Float): Float = if (phase < 0.5f) phase * 2f else (1f - phase) * 2f

    private fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val output = FloatArray(1)
        android.location.Location.distanceBetween(lat1, lon1, lat2, lon2, output)
        return output[0].toDouble()
    }

    private fun formatDistance(distanceMeters: Double): String = when {
        distanceMeters >= 1_000 -> String.format(java.util.Locale.US, "%.1f km", distanceMeters / 1_000.0)
        else -> String.format(java.util.Locale.US, "%.0f m", distanceMeters)
    }

    private fun dp(value: Float): Float = value * resources.displayMetrics.density

    private fun sp(value: Float): Float = value * resources.displayMetrics.scaledDensity
}
