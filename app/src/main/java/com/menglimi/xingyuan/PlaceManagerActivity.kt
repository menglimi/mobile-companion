package com.menglimi.xingyuan

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.location.Location
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class PlaceManagerActivity : Activity() {
    private val tokens: ThemeTokens get() = ThemeSettings.tokens(this)
    private lateinit var store: PlaceStore
    private lateinit var content: LinearLayout
    private var initialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initializePage()
    }

    private fun initializePage() {
        initialized = false
        runCatching {
            store = PlaceStore(this)
            enableGlassEdgeToEdge(window)
            val shell = buildContent().also(::applyGlassSystemInsets)
            setContentView(shell)
            applyPendingFadeIn(shell)
            initialized = true
            renderPlaces()
        }.onFailure { error ->
            showActivityFailure("地点管理", error, ::initializePage)
        }
    }

    override fun onResume() {
        super.onResume()
        if (initialized) {
            runCatching { renderPlaces() }.onFailure { error ->
                initialized = false
                showActivityFailure("地点管理", error, ::initializePage)
            }
        }
    }

    private fun buildContent(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GlassBackgroundDrawable(this@PlaceManagerActivity)
        setPadding(dp(20), dp(12), dp(20), dp(16))
        val header = LinearLayout(this@PlaceManagerActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(secondaryButton(this@PlaceManagerActivity, "返回") { finish() }, LinearLayout.LayoutParams(dp(78), dp(44)))
        header.addView(TextView(this@PlaceManagerActivity).apply {
            text = "地点管理"
            glassText(23f, tokens.text.primary, true)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
        addView(header)
        addView(TextView(this@PlaceManagerActivity).apply {
            text = "地点中心与识别半径只保存在本机。实时距离只基于本次前台位置共享，不会将历史位置长期保留。"
            glassText(12f, tokens.text.tertiary)
            setPadding(0, dp(8), 0, dp(12))
            setLineSpacing(0f, 1.18f)
        })
        addView(LinearLayout(this@PlaceManagerActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = glassPanel(this@PlaceManagerActivity, withAlpha(tokens.accent.base, 64))
            addView(TextView(this@PlaceManagerActivity).apply {
                text = "已保存地点"
                glassText(12f, tokens.text.tertiary, true)
            })
            addView(TextView(this@PlaceManagerActivity).apply {
                text = "在位置页标记当前位置后，会显示在这里"
                glassText(16f, tokens.text.primary, true)
                setPadding(0, dp(5), 0, 0)
            })
        })
        val scroll = ScrollView(this@PlaceManagerActivity)
        content = LinearLayout(this@PlaceManagerActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        scroll.addView(content)
        addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun renderPlaces() {
        if (!::content.isInitialized) return
        content.removeAllViews()
        val places = store.places()
        if (places.isEmpty()) {
            content.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), dp(32), dp(20), dp(20))
                addView(TextView(this@PlaceManagerActivity).apply {
                    text = "还没有标记地点"
                    glassText(18f, tokens.text.primary, true)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@PlaceManagerActivity).apply {
                    text = "先在位置页开启前台位置共享，再将当前位置保存为家、公司或自定义地点。"
                    glassText(13f, tokens.text.secondary)
                    gravity = Gravity.CENTER
                    setLineSpacing(0f, 1.2f)
                    setPadding(0, dp(8), 0, dp(16))
                })
                addView(primaryButton(this@PlaceManagerActivity, "返回位置页") { finish() }, LinearLayout.LayoutParams(-1, dp(50)))
            })
            return
        }
        content.addView(TextView(this).apply {
            text = "已保存 ${places.size} 个地点 · 当前位置由 GPS 自动匹配"
            glassText(12f, tokens.text.secondary, true)
            setPadding(dp(2), dp(4), dp(2), dp(8))
        })
        places.forEach { place ->
            val panel = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(14))
                background = glassPanel(this@PlaceManagerActivity)
            }
            val titleRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            titleRow.addView(TextView(this).apply {
                text = place.name
                glassText(18f, tokens.text.primary, true)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            panel.addView(titleRow)
            panel.addView(TextView(this).apply {
                text = placeDetails(place)
                glassText(12f, tokens.text.tertiary)
                setPadding(0, dp(4), 0, dp(10))
            })
            panel.addView(row(this,
                secondaryButton(this, "编辑") { editPlace(place) },
                secondaryButton(this, "删除") { confirmDelete(place) },
            ), LinearLayout.LayoutParams(-1, dp(44)))
            content.addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        content.staggerChildren(force = true)
    }

    override fun finish() {
        super.finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    private fun editPlace(place: PlaceRecord) {
        val name = glassEditText(this, "地点名称")
        name.setText(place.name)
        val radius = glassEditText(this, "识别半径（米）")
        radius.inputType = InputType.TYPE_CLASS_NUMBER
        radius.setText(String.format(java.util.Locale.ROOT, "%d", place.radiusMeters))
        val aliases = glassEditText(this, "别名，用逗号分隔，例如 单位、办公室")
        aliases.setText(place.aliases.joinToString("、"))
        val parentName = glassEditText(this, "上级地点，例如 科技园、公司")
        parentName.setText(place.parentName)
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        form.addView(name, LinearLayout.LayoutParams(-1, dp(48)))
        form.addView(radius, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        form.addView(aliases, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        form.addView(parentName, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        val sheet = GlassSheet(this)
        sheet.title("编辑地点")
            .content(form)
            .negativeButton("取消") { }
            .positiveButton("保存") {
                val updatedName = name.text.toString().trim().take(40)
                if (updatedName.isBlank()) return@positiveButton
                val updatedRadius = radius.text.toString().toIntOrNull()?.coerceIn(20, 5_000) ?: place.radiusMeters
                val kind = when (updatedName) { "家" -> "home"; "公司" -> "work"; else -> "custom" }
                val updatedAliases = aliases.text.toString().split(',', '，', '、')
                    .map { it.trim().take(40) }.filter { it.isNotBlank() && it != updatedName }.distinct().take(8)
                val updated = place.copy(
                    name = updatedName,
                    kind = kind,
                    radiusMeters = updatedRadius,
                    aliases = updatedAliases,
                    parentName = parentName.text.toString().trim().take(40),
                )
                val values = store.places().map { current -> if (current.id == place.id) updated else current }
                store.save(values)
                renderPlaces()
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun confirmDelete(place: PlaceRecord) {
        val sheet = GlassSheet(this)
        sheet.title("删除${place.name}？")
            .message("只删除本机保存的地点中心与识别半径，不会撤销当前已发送的位置。")
            .negativeButton("取消") { }
            .positiveButton("删除") {
                val values = store.places().filterNot { it.id == place.id }
                store.save(values)
                renderPlaces()
                sheet.requestDismiss()
            }
        sheet.show()
    }

    private fun kindLabel(kind: String): String = when (kind) {
        "home" -> "家"
        "work" -> "工作地点"
        else -> "自定义地点"
    }

    private fun placeDetails(place: PlaceRecord): String {
        val coordinates = String.format(java.util.Locale.US, "坐标 %.6f, %.6f", place.latitude, place.longitude)
        val relation = buildList {
            if (place.parentName.isNotBlank()) add("位于 ${place.parentName}")
            if (place.aliases.isNotEmpty()) add("别名 ${place.aliases.joinToString("、")}")
        }.joinToString(" · ")
        val snapshot = store.lastLocation()
        val proximity = snapshot?.let {
            val distance = distanceMeters(it.latitude, it.longitude, place.latitude, place.longitude)
            val distanceText = formatDistance(distance)
            if (distance <= place.radiusMeters) "当前位置：已在范围内（距中心 $distanceText）"
            else "距当前位置 $distanceText（范围外）"
        } ?: "暂无本次前台定位，开启位置共享后显示距离"
        return listOf("${kindLabel(place.kind)} · 识别半径 ${place.radiusMeters} 米", relation, coordinates, proximity)
            .filter { it.isNotBlank() }.joinToString("\n")
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val output = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, output)
        return output[0].toDouble()
    }

    private fun formatDistance(distanceMeters: Double): String = when {
        distanceMeters >= 1_000 -> String.format(java.util.Locale.US, "%.1f km", distanceMeters / 1_000.0)
        else -> String.format(java.util.Locale.US, "%.0f 米", distanceMeters)
    }
}
