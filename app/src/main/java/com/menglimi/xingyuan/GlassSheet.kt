package com.menglimi.xingyuan

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 玻璃底部面板：替代系统 AlertDialog 的统一弹层。
 * 面板自下而上滑入（系统级窗口蒙层负责压暗），支持下拉关闭；
 * 表单输入沿用 Dialog 默认键盘行为，与旧弹窗一致。
 */
class GlassSheet(private val context: Context) {
    private val panel: LinearLayout
    private val contentHost: LinearLayout
    private val buttonRow: LinearLayout
    private val dragZone: FrameLayout
    private var dialog: Dialog? = null
    private var dismissing = false

    var cancelable = true
    private var dismissLocked = false
    private var dismissAction: (() -> Unit)? = null

    init {
        val density = context.resources.displayMetrics.density

        dragZone = FrameLayout(context)
        panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanelSheet(context)
            setPadding(
                (20 * density).toInt(),
                (10 * density).toInt(),
                (20 * density).toInt(),
                (18 * density).toInt(),
            )
        }
        dragZone.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ).apply {
            leftMargin = (12 * density).toInt()
            rightMargin = (12 * density).toInt()
            bottomMargin = (14 * density).toInt()
        })

        // 下拉把手：也是拖拽热区的一部分
        val grabber = View(context).apply {
            background = grabberDrawable(context)
        }
        panel.addView(
            grabber,
            LinearLayout.LayoutParams((38 * density).toInt(), (5 * density).toInt()).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = (4 * density).toInt()
                bottomMargin = (10 * density).toInt()
            },
        )

        val scroll = BoundedScrollView(context).apply {
            // 弹层在独立窗口里，拿不到 Activity 的玻璃背板；同时横屏高度有限。
            // 用屏幕高度的 72% 作为内容上限，超出部分内部滚动，按钮行始终可见。
            maxHeightPx = (context.resources.displayMetrics.heightPixels * 0.72f).toInt()
            isVerticalScrollBarEnabled = false
        }
        contentHost = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(contentHost)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        buttonRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, (6 * density).toInt(), 0, 0)
        }
        panel.addView(buttonRow, LinearLayout.LayoutParams(-1, (52 * density).toInt()))
        installDragDismiss()
    }

    fun title(text: String): GlassSheet {
        contentHost.addView(
            TextView(context).apply {
                this.text = text
                glassText(19f, null, true)
                setPadding(0, 0, 0, context.dp(8))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        return this
    }

    fun message(text: String): GlassSheet {
        contentHost.addView(
            TextView(context).apply {
                this.text = text
                glassText(13.5f, ThemeSettings.tokens(context).text.secondary)
                setLineSpacing(0f, 1.28f)
                setPadding(0, 0, 0, context.dp(10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        return this
    }

    fun content(view: View): GlassSheet {
        contentHost.addView(view, LinearLayout.LayoutParams(-1, -2))
        return this
    }

    fun positiveButton(label: String, onClick: (GlassSheet) -> Unit = {}): GlassSheet {
        val button = primaryButton(context, label) {
            onClick(this)
        }
        button.pressScale()
        buttonRow.addView(button, LinearLayout.LayoutParams(0, (48 * densityValue()).toInt(), 1f).apply {
            marginStart = context.dp(8)
        })
        return this
    }

    /** 带加载态的主按钮（配对等长操作使用），回调拿到 LoadingButton 以切换状态。 */
    fun positiveLoadingButton(label: String, onClick: (GlassSheet, LoadingButton) -> Unit): GlassSheet {
        val loading = LoadingButton(
            context,
            primaryButton(context, label) { },
        )
        loading.button.setOnClickListener { onClick(this, loading) }
        buttonRow.addView(loading, LinearLayout.LayoutParams(0, (48 * densityValue()).toInt(), 1f).apply {
            marginStart = context.dp(8)
        })
        return this
    }

    fun negativeButton(label: String, onClick: (GlassSheet) -> Unit = {}): GlassSheet {
        val button = secondaryButton(context, label) {
            onClick(this)
            requestDismiss()
        }
        button.pressScale()
        buttonRow.addView(button, 0, LinearLayout.LayoutParams(0, (48 * densityValue()).toInt(), 1f).apply {
            marginEnd = context.dp(8)
        })
        return this
    }

    fun neutralButton(label: String, onClick: (GlassSheet) -> Unit = {}): GlassSheet {
        val button = secondaryButton(context, label) {
            onClick(this)
        }
        button.pressScale()
        buttonRow.addView(button, 0, LinearLayout.LayoutParams(0, (48 * densityValue()).toInt(), 1f).apply {
            marginEnd = context.dp(8)
        })
        return this
    }

    fun onDismiss(action: () -> Unit): GlassSheet {
        dismissAction = action
        return this
    }

    /**
     * 请求性锁：在配对等操作进行中时，返回键、点外与下拉都不得关闭面板。
     * 必须同步 Dialog 的 cancelable，否则系统返回键会绕过锁直接关窗。
     */
    fun setDismissLocked(locked: Boolean) {
        dismissLocked = locked
        dialog?.let { shown ->
            if (!shown.isShowing) return
            val interactive = cancelable && !locked
            shown.setCancelable(interactive)
            shown.setCanceledOnTouchOutside(interactive)
        }
    }

    fun show() {
        if (dialog != null) return
        val created = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setContentView(dragZone, FrameLayout.LayoutParams(-1, -1))
            window?.let { window ->
                window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                // 底部居中 + 最大 640dp：横屏/平板上不会把一张表单拉成 2560px 宽。
                window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
                val screenWidth = context.resources.displayMetrics.widthPixels
                val width = minOf(screenWidth - context.dp(24), context.dp(640))
                    .coerceAtLeast(context.dp(260))
                window.setLayout(width, -2)
                window.setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE,
                )
                // 浅色主题下灰色遮罩在白底上太重，压低一档
                window.setDimAmount(if (ThemeSettings.isLight(context)) 0.38f else 0.55f)
                @Suppress("DEPRECATION")
                window.setWindowAnimations(0)
            }
            val interactive = cancelable && !dismissLocked
            setCanceledOnTouchOutside(interactive)
            setCancelable(interactive)
            setOnCancelListener { requestDismiss() }
        }
        dialog = created
        created.show()
        enterPanel()
    }

    /** 供回调主动关闭面板；锁定期间忽略。 */
    fun requestDismiss() {
        if (dismissLocked) return
        dismiss()
    }

    fun dismiss() {
        val target = dialog ?: return
        if (dismissing) return
        dismissing = true
        if (Design.isReducedMotion(context)) {
            target.dismiss()
            finishDismiss()
            return
        }
        panel.animate()
            .translationY(panel.height.toFloat() * 1.1f)
            .alpha(0.4f)
            .setDuration(Design.DURATION_FAST_MS + 60L)
            .setInterpolator(Design.ExitInterpolator)
            .withEndAction {
                target.dismiss()
                finishDismiss()
            }
            .start()
    }

    private fun finishDismiss() {
        dialog = null
        dismissing = false
        dismissAction?.invoke()
    }

    private fun enterPanel() {
        if (Design.isReducedMotion(context)) return
        panel.alpha = 0f
        panel.post {
            if (dialog == null) return@post
            panel.translationY = panel.height.toFloat() * 0.5f
            panel.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(Design.DURATION_SHEET_MS)
                .setInterpolator(Design.EnterInterpolator)
                .start()
        }
    }

    private fun installDragDismiss() {
        var startY = 0f
        var dragging = false
        dragZone.setOnTouchListener { _, event ->
            if (!cancelable || dismissLocked) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    startY = event.rawY
                    panel.animate().cancel()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        panel.translationY = (event.rawY - startY).coerceAtLeast(0f)
                    }
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        val moved = panel.translationY
                        dragging = false
                        if (moved > panel.height * 0.28f || moved > context.dp(140)) {
                            dismiss()
                        } else {
                            panel.animate()
                                .translationY(0f)
                                .setDuration(Design.DURATION_SLOW_MS)
                                .setInterpolator(Design.SpringInterpolator)
                                .start()
                        }
                    }
                    dragging
                }
                else -> false
            }
        }
    }

    private fun densityValue(): Float = context.resources.displayMetrics.density
}

/**
 * 面板专用更强的玻璃底色。
 *
 * 弹层是独立 Dialog 窗口，无法读取 Activity 的 GlassBackgroundDrawable 快照，
 * 只靠半透明会让背后的页面文字透上来、两层内容糊在一起。因此这里把
 * 「强表面色」压到接近不透明，同时保留描边、噪点与顶部高光，观感仍是玻璃，
 * 但可读性优先。
 */
internal fun glassPanelSheet(context: Context) = GlassSurface(context).apply {
    val tokens = ThemeSettings.tokens(context)
    val base = ThemeSettings.strongSurfaceTint(context)
    val solid = Color.argb(
        232,
        Color.red(base),
        Color.green(base),
        Color.blue(base),
    )
    val bottom = Color.argb(
        214,
        Color.red(base),
        Color.green(base),
        Color.blue(base),
    )
    configure(
        radiusDp = Design.RADIUS_SHEET_DP,
        tintColor = solid,
        strokeColor = tokens.glass.stroke,
        endColor = bottom,
    )
}

/** 内容区限高：超出后在面板内部滚动，避免横屏时把按钮行顶出屏幕。 */
private class BoundedScrollView(context: Context) : ScrollView(context) {
    var maxHeightPx: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val capped = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}

internal fun grabberDrawable(context: Context) = android.graphics.drawable.GradientDrawable().apply {
    cornerRadius = context.dp(3).toFloat()
    setColor(withAlpha(ThemeSettings.tokens(context).text.secondary, 110))
}
