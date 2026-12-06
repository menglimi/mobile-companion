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
import android.graphics.RectF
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
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 按当前屏幕比例裁剪壁纸，避免保存后再次自动居中导致主体偏移。 */
class WallpaperCropActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var imageView: ImageView
    private var source: Bitmap? = null
    private val transform = Matrix()
    private var minScale = 1f
    private var maxScale = 6f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    private val scaleDetector by lazy {
        ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val current = currentScale()
                val next = (current * detector.scaleFactor).coerceIn(minScale, maxScale)
                transform.postScale(next / current, next / current, detector.focusX, detector.focusY)
                imageView.imageMatrix = transform
                return true
            }
        })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_SOURCE_URI)?.let(Uri::parse) ?: run { finish(); return }
        val bitmap = runCatching { loadSampled(this, uri, MAX_SOURCE_PX) }.getOrNull()
        if (bitmap == null) {
            Toast.makeText(this, "读不出这张图片，换一张试试", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        source = bitmap
        setContentView(buildContent(bitmap))
        applyPendingFadeIn(root)
    }

    private fun buildContent(bitmap: Bitmap): View {
        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(10, 12, 13)) }
        imageView = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.MATRIX
            setOnTouchListener { _, event -> handleTouch(event) }
        }
        root.addView(imageView, FrameLayout.LayoutParams(-1, -1))
        root.addView(Overlay(this) { cropRect() }, FrameLayout.LayoutParams(-1, -1))
        root.addView(topBar(), FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        root.addView(bottomBar(), FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        root.post {
            val frame = cropRect()
            minScale = max(frame.width() / bitmap.width, frame.height() / bitmap.height)
            maxScale = minScale * 5f
            transform.setScale(minScale, minScale)
            transform.postTranslate(frame.centerX() - bitmap.width * minScale / 2f, frame.centerY() - bitmap.height * minScale / 2f)
            imageView.imageMatrix = transform
        }
        return root
    }

    private fun cropRect(): RectF {
        val ratio = root.width.coerceAtLeast(1).toFloat() / root.height.coerceAtLeast(1).toFloat()
        var width = root.width * 0.92f
        var height = width / ratio
        val maxHeight = root.height * 0.72f
        if (height > maxHeight) { height = maxHeight; width = height * ratio }
        return RectF((root.width - width) / 2f, (root.height - height) / 2f, (root.width + width) / 2f, (root.height + height) / 2f)
    }

    @Suppress("ClickableViewAccessibility")
    private fun handleTouch(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.x; lastY = event.y; dragging = true }
            MotionEvent.ACTION_MOVE -> if (dragging && !scaleDetector.isInProgress) {
                transform.postTranslate(event.x - lastX, event.y - lastY)
                imageView.imageMatrix = transform
                lastX = event.x; lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun currentScale(): Float {
        val values = FloatArray(9)
        transform.getValues(values)
        return sqrt(values[0] * values[0] + values[3] * values[3]).coerceAtLeast(0.0001f)
    }

    private fun topBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(14)); setBackgroundColor(Color.argb(205, 10, 12, 13))
        addView(action("取消") { finish() })
        addView(TextView(this@WallpaperCropActivity).apply { text = "裁剪壁纸"; setTextColor(ThemeSettings.tokens(this@WallpaperCropActivity).text.primary); textSize = 16f; gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(action("完成") { commit() })
    }

    private fun bottomBar(): View = TextView(this).apply {
        text = "拖动移动 · 双指缩放 · 保留框内画面"
        setTextColor(Color.argb(210, 226, 236, 238)); textSize = 12f; gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(22)); setBackgroundColor(Color.argb(205, 10, 12, 13))
    }

    private fun action(label: String, click: () -> Unit): TextView = TextView(this).apply {
        text = label; textSize = 15f; setTypeface(typeface, android.graphics.Typeface.BOLD)
        setTextColor(if (label == "完成") ThemeSettings.tokens(this@WallpaperCropActivity).accent.strong else ThemeSettings.tokens(this@WallpaperCropActivity).text.secondary)
        setPadding(dp(6), dp(6), dp(6), dp(6)); setOnClickListener { click() }
    }

    private fun commit() {
        val bitmap = source ?: return
        val inverse = Matrix()
        if (!transform.invert(inverse)) return
        val frame = cropRect()
        val center = floatArrayOf(frame.centerX(), frame.centerY())
        inverse.mapPoints(center)
        val scale = currentScale()
        val cropWidth = (frame.width() / scale).toInt().coerceAtLeast(1).coerceAtMost(bitmap.width)
        val cropHeight = (frame.height() / scale).toInt().coerceAtLeast(1).coerceAtMost(bitmap.height)
        val left = (center[0] - cropWidth / 2f).toInt().coerceIn(0, bitmap.width - cropWidth)
        val top = (center[1] - cropHeight / 2f).toInt().coerceIn(0, bitmap.height - cropHeight)
        val cropped = Bitmap.createBitmap(bitmap, left, top, cropWidth, cropHeight)
        val target = File(filesDir, "wallpaper-${System.currentTimeMillis()}.jpg")
        runCatching { FileOutputStream(target).use { cropped.compress(Bitmap.CompressFormat.JPEG, 92, it) } }
            .onFailure { Toast.makeText(this, "保存失败，请重试", Toast.LENGTH_SHORT).show(); return }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_RESULT_URI, Uri.fromFile(target).toString()))
        finish()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private class Overlay(context: Context, private val rectProvider: () -> RectF) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(185, 0, 0, 0) }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2f; color = Color.argb(220, 255, 255, 255) }
        private val path = Path()
        override fun onDraw(canvas: Canvas) {
            val rect = rectProvider(); path.reset(); path.fillType = Path.FillType.EVEN_ODD
            path.addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW); path.addRect(rect, Path.Direction.CCW)
            canvas.drawPath(path, paint); canvas.drawRect(rect, stroke)
        }
    }

    companion object {
        const val EXTRA_SOURCE_URI = "source_uri"
        const val EXTRA_RESULT_URI = "result_uri"
        private const val MAX_SOURCE_PX = 2400
        fun intent(context: Context, source: Uri): Intent = Intent(context, WallpaperCropActivity::class.java).putExtra(EXTRA_SOURCE_URI, source.toString())
        private fun loadSampled(context: Context, uri: Uri, maxPx: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
            var sample = 1
            while (bounds.outWidth / sample > maxPx || bounds.outHeight / sample > maxPx) sample *= 2
            return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) }
        }
    }
}
