package com.menglimi.xingyuan

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class PrivacyActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableGlassEdgeToEdge(window)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(getColor(R.color.glass_night))
        }
        root.addView(buildToolbar(), LinearLayout.LayoutParams(-1, dp(56)))
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackground(GlassBackgroundDrawable(this@PrivacyActivity))
        }
        scroll.addView(
            TextView(this).apply {
                text = getString(
                    when {
                        BuildConfig.ENABLE_LOCATION_SHARING -> R.string.privacy_summary_location
                        else -> R.string.privacy_summary_core
                    },
                )
                glassText(14f, tokens.text.secondary)
                setLineSpacing(dp(3).toFloat(), 1.15f)
                setPadding(dp(20), dp(20), dp(20), dp(28))
            },
        )
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        applyGlassSystemInsets(root)
        setContentView(root)
        applyPendingFadeIn(root)
        scroll.post { (scroll.getChildAt(0) as? View)?.slideIn(MotionSide.BOTTOM, distanceDp = 16) }
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun buildToolbar(): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(4), dp(12), dp(4))
        background = glassPanel(this@PrivacyActivity, ThemeSettings.strongSurfaceTint(this@PrivacyActivity))
        addView(
            iconButton(this@PrivacyActivity, R.drawable.ic_arrow_back, getString(R.string.privacy_back)) {
                finish()
            },
            LinearLayout.LayoutParams(dp(48), dp(48)),
        )
        addView(
            TextView(this@PrivacyActivity).apply {
                text = getString(R.string.privacy_title)
                glassText(16f, tokens.text.primary, true)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, 0, 0)
            },
            LinearLayout.LayoutParams(0, -1, 1f),
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
