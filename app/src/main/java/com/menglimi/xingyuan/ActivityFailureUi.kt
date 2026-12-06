package com.menglimi.xingyuan

import android.app.Activity
import android.graphics.Color
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

fun Activity.showActivityFailure(title: String, error: Throwable, retry: () -> Unit) {
    val diagnostic = "${error.javaClass.simpleName}: ${error.message.orEmpty()}".take(400)
    runCatching {
        openFileOutput("last_activity_error.txt", Activity.MODE_PRIVATE).bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write(title)
            writer.newLine()
            writer.write(diagnostic)
            writer.newLine()
            error.stackTrace.take(18).forEach { writer.write(it.toString()); writer.newLine() }
        }
    }
    val tokens = ThemeSettings.tokens(this)
    // 先在外部取好：apply 作用域里 this 指向 LinearLayout，拿不到 Activity
    val panelTint = ThemeSettings.strongSurfaceTint(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(24), dp(24), dp(24))
        setBackgroundColor(panelTint)
    }
    root.addView(TextView(this).apply {
        text = getString(R.string.activity_failure_title, title)
        textSize = 21f
        setTextColor(tokens.text.primary)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
    })
    root.addView(TextView(this).apply {
        text = getString(R.string.activity_failure_message, diagnostic)
        textSize = 13f
        setTextColor(tokens.text.secondary)
        gravity = Gravity.CENTER
        setPadding(0, dp(14), 0, dp(20))
    })
    root.addView(Button(this).apply {
        text = "重试"
        isAllCaps = false
        setOnClickListener { retry() }
    }, LinearLayout.LayoutParams(-1, dp(50)))
    root.addView(Button(this).apply {
        text = "返回"
        isAllCaps = false
        setOnClickListener { finish() }
    }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })
    setContentView(root)
}
