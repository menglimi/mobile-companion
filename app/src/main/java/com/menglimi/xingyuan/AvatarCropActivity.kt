package com.menglimi.xingyuan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 头像裁剪：圆形取景框 + 拖动缩放，裁剪结果按正方形存盘。
 *
 * 存正方形而不是直接存圆形，是为了让头像在任何尺寸下都能靠
 * clipToOutline 现裁，不会出现放大后的锯齿。
 */
class AvatarCropActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)

    private lateinit var imageView: ImageView
    private var sourceBitmap: Bitmap? = null
    private val transform = Matrix()
    private var minScale = 1f
    private var maxScale = 6f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var dragging = false

    private val cropRadiusPx get() = minOf(resources.displayMetrics.widthPixels, cropViewHeight()) * 0.38f

    private lateinit var cropHost: FrameLayout
    private var measuredHeight = 0

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = currentScale() * detector.scaleFactor
                val clamped = next.coerceIn(minScale, maxScale)
                val factor = clamped / currentScale()
                transform.postScale(factor, factor, detector.focusX, detector.focusY)
                applyTransform()
                return true
            }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_SOURCE_URI)?.let { Uri.parse(it) }
        if (uri == null) {
            finish()
            return
        }
        val bitmap = runCatching { loadSampled(this, uri, MAX_SOURCE_PX) }.getOrNull()
        if (bitmap == null) {
            Toast.makeText(this, "读不出这张图片，换一张试试", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        sourceBitmap = bitmap
        setContentView(buildContent(bitmap))
        applyPendingFadeIn(cropHost)
    }

    private fun buildContent(bitmap: Bitmap): View {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(10, 12, 13))
        }
        cropHost = root

        imageView = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.MATRIX
        }
        root.addView(imageView, FrameLayout.LayoutParams(-1, -1))

        root.addView(CropOverlayView(this) { cropRadiusPx }, FrameLayout.LayoutParams(-1, -1))
        root.addView(buildTopBar(), FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(buildBottomBar(), FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        // 初始：按取景框大小铺满并居中，之后由手势接管
        root.post {
            measuredHeight = root.height
            val diameter = cropRadiusPx * 2f
            val base = max(diameter / bitmap.width.toFloat(), diameter / bitmap.height.toFloat())
            minScale = base
            maxScale = base * 5f
            transform.setScale(base, base)
            transform.postTranslate(
                (root.width - bitmap.width * base) / 2f,
                (root.height - bitmap.height * base) / 2f,
            )
            applyTransform()
        }

        imageView.setOnTouchListener { _, event -> handleTouch(event) }
        return root
    }

    @Suppress("ClickableViewAccessibility")
    private fun handleTouch(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastTouchX = event.x
                lastTouchY = event.y
                dragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging && !scaleDetector.isInProgress) {
                    transform.postTranslate(event.x - lastTouchX, event.y - lastTouchY)
                    applyTransform()
                    lastTouchX = event.x
                    lastTouchY = event.y
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun applyTransform() {
        transform.postConcat(IDENTITY)
        imageView.imageMatrix = transform
    }

    private fun currentScale(): Float {
        val values = FloatArray(9)
        transform.getValues(values)
        return sqrt(values[0] * values[0] + values[3] * values[3]).coerceAtLeast(0.0001f)
    }

    private fun cropViewHeight(): Int = if (measuredHeight > 0) measuredHeight else resources.displayMetrics.heightPixels

    // ------------------------------------------------------------------
    // 操作栏
    // ------------------------------------------------------------------

    private fun buildTopBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14))
        setBackgroundColor(withAlpha(Color.rgb(10, 12, 13), 200))
        addView(barButton("取消") { finish() })
        addView(TextView(this@AvatarCropActivity).apply {
            text = "裁剪头像"
            setTextColor(tokens.text.primary)
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(barButton("完成") { commit() })
    }

    private fun buildBottomBar(): View = TextView(this).apply {
        text = "拖动移动 · 双指缩放 · 只保留圆圈内的部分"
        setTextColor(withAlpha(Color.rgb(226, 236, 238), 200))
        textSize = 12f
        gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(22))
        setBackgroundColor(withAlpha(Color.rgb(10, 12, 13), 200))
    }

    private fun barButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        setTextColor(if (label == "完成") tokens.accent.strong else tokens.text.secondary)
        textSize = 15f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setOnClickListener { onClick() }
    }

    // ------------------------------------------------------------------
    // 裁剪与保存
    // ------------------------------------------------------------------

    private fun commit() {
        val bitmap = sourceBitmap ?: return
        val cropped = runCatching { cropToSquare(bitmap) }.getOrNull()
        if (cropped == null) {
            toast("裁剪失败，换一张试试")
            return
        }
        if (!CompanionProfile.saveAvatarBitmap(this, cropped)) {
            toast("保存失败，请重试")
            return
        }
        setResult(RESULT_OK)
        finish()
    }

    /** 把取景框的圆映射回原图坐标，取外切正方形。 */
    private fun cropToSquare(bitmap: Bitmap): Bitmap? {
        val inverse = Matrix()
        if (!transform.invert(inverse)) return null
        val center = floatArrayOf(imageView.width / 2f, imageView.height / 2f)
        inverse.mapPoints(center)
        val scale = currentScale()
        var radius = (cropRadiusPx) / scale
        if (radius < 1f) return null

        // 半径超出图片范围时收回到图片能覆盖的最大圆
        radius = minOf(radius, bitmap.width / 2f, bitmap.height / 2f)
        val size = (radius * 2).toInt().coerceAtMost(minOf(bitmap.width, bitmap.height)).coerceAtLeast(1)
        val left = (center[0] - size / 2f).toInt().coerceIn(0, bitmap.width - size)
        val top = (center[1] - size / 2f).toInt().coerceIn(0, bitmap.height - size)
        val square = Bitmap.createBitmap(bitmap, left, top, size, size)

        // 统一到输出尺寸，避免超大图存进私有目录
        return if (square.width > CompanionProfile.AVATAR_PX) {
            Bitmap.createScaledBitmap(square, CompanionProfile.AVATAR_PX, CompanionProfile.AVATAR_PX, true)
        } else {
            square
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** 圆形取景框：四周压暗，中间留一个透光的圆。 */
    private class CropOverlayView(
        context: Context,
        private val radiusProvider: () -> Float,
    ) : View(context) {
        private val maskPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#C8000000")
        }
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = context.dp(2).toFloat()
            color = Color.argb(180, 255, 255, 255)
        }
        private val path = Path()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val radius = radiusProvider()
            path.reset()
            path.fillType = Path.FillType.EVEN_ODD
            path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW)
            path.addCircle(width / 2f, height / 2f, radius, Path.Direction.CCW)
            canvas.drawPath(path, maskPaint)
            canvas.drawCircle(width / 2f, height / 2f, radius, ringPaint)
        }
    }

    companion object {
        const val EXTRA_SOURCE_URI = "source_uri"
        private const val MAX_SOURCE_PX = 1600
        private val IDENTITY = Matrix()

        fun intent(context: Context, source: Uri): Intent =
            Intent(context, AvatarCropActivity::class.java).putExtra(EXTRA_SOURCE_URI, source.toString())

        private fun loadSampled(context: Context, uri: Uri, maxPx: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            val sample = if (longest > maxPx) (longest / maxPx).coerceAtLeast(1) else 1
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            return context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, options)
            }
        }
    }
}
