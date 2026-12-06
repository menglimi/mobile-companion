package com.menglimi.xingyuan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream

/**
 * 陪伴形象：Bot 的头像与称呼。
 *
 * 目前只作用于本机显示（一起读的共读条、划词提问等）。
 * 后端 persona 里的 bot_name 是另一套配置，改这里不会影响 Bot 在对话里的自称。
 */
object CompanionProfile {
    private const val PREFS = "companion_profile"
    private const val KEY_NAME = "name"
    private const val KEY_SYNCED_NAME = "synced_name"
    private const val KEY_AVATAR = "avatar_path"
    const val DEFAULT_NAME = "星愿"
    /** 头像存储边长，也是裁剪输出的尺寸。 */
    const val AVATAR_PX = 512
    private const val AVATAR_FILE = "companion_avatar.png"

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * 生效的称呼，优先级：陪伴插件配置 > 离线时的本机值 > 默认。
     *
     * 插件配置是唯一真源，终端设置页只是它的远程入口；
     * 只有写不回插件时才会落到本机，等下次连上再由插件值覆盖。
     */
    fun name(context: Context): String {
        val synced = prefs(context).getString(KEY_SYNCED_NAME, "").orEmpty().trim()
        if (synced.isNotBlank()) return synced.take(12)
        val local = prefs(context).getString(KEY_NAME, "").orEmpty().trim()
        if (local.isNotBlank()) return local.take(12)
        return DEFAULT_NAME
    }

    /** 网关同步下来的称呼。插件有值时清掉本机覆盖，避免两边长期分叉。 */
    fun applySyncedName(context: Context, value: String) {
        val name = value.trim().take(12)
        prefs(context).edit()
            .putString(KEY_SYNCED_NAME, name)
            .putString(KEY_NAME, "")
            .apply()
    }

    /** 离线兜底：仅当写不回陪伴插件时使用。 */
    fun saveLocalName(context: Context, value: String) {
        prefs(context).edit().putString(KEY_NAME, value.trim().take(12)).apply()
    }

    /** 清除本机覆盖，回到陪伴插件配置的值。 */
    fun clearLocalName(context: Context) {
        prefs(context).edit().putString(KEY_NAME, "").apply()
    }

    fun hasLocalOverride(context: Context): Boolean =
        prefs(context).getString(KEY_NAME, "").orEmpty().isNotBlank()

    fun isCustomName(context: Context): Boolean = name(context) != DEFAULT_NAME

    private fun avatarFile(context: Context): File = File(context.filesDir, AVATAR_FILE)

    fun hasAvatar(context: Context): Boolean = avatarFile(context).exists()

    /**
     * 把相册选中的图片压缩后存进私有目录，失败返回 false 由调用方提示。
     *
     * 走 ACTION_OPEN_DOCUMENT 拿到的 URI 由系统授予临时读权限，
     * 因此不需要声明 READ_EXTERNAL_STORAGE / READ_MEDIA_IMAGES。
     */
    fun clearAvatar(context: Context) {
        runCatching { avatarFile(context).delete() }
    }

    /** 裁剪页直接把结果位图存进来，省掉一次编解码。用 PNG 保留透明，四角不会发黑。 */
    fun saveAvatarBitmap(context: Context, bitmap: Bitmap): Boolean = runCatching {
        val target = avatarFile(context)
        val previous = runCatching { BitmapFactory.decodeFile(target.absolutePath) }.getOrNull()
        FileOutputStream(target).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.flush()
        }
        previous?.recycle()
        true
    }.getOrDefault(false)

    /** 自定义头像，没有则返回 null 由调用方回落到默认图形。 */
    fun avatarDrawable(context: Context): Drawable? {
        if (!hasAvatar(context)) return null
        val bitmap = BitmapFactory.decodeFile(avatarFile(context).absolutePath) ?: return null
        return BitmapDrawable(context.resources, bitmap)
    }

    fun avatarBitmap(context: Context): Bitmap? {
        if (!hasAvatar(context)) return null
        return runCatching { BitmapFactory.decodeFile(avatarFile(context).absolutePath) }.getOrNull()
    }

}

/**
 * 没有自定义头像时的回退图形。
 * 设置页用强调色的圆；首页 hero 和通话页原本就是放 app logo，保持原样更符合预期。
 */
enum class CompanionAvatarFallback { ACCENT_CIRCLE, APP_LOGO }

private val circleOutline = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        outline.setOval(0, 0, view.width, view.height)
    }
}

/**
 * 把陪伴头像装进 ImageView：有自定义图就圆形裁剪显示，没有则按 fallback 回落。
 * 两种情况都保持同一个圆形轮廓，避免有无头像时布局和形状跳变。
 */
fun ImageView.bindCompanionAvatar(
    context: Context,
    fallback: CompanionAvatarFallback = CompanionAvatarFallback.ACCENT_CIRCLE,
) {
    clipToOutline = true
    outlineProvider = circleOutline
    val bitmap = CompanionProfile.avatarBitmap(context)
    if (bitmap != null) {
        // 用 BitmapShader 直接画圆，而不是只依赖 clipToOutline：
        // 某些 ROM 在 ImageView + BitmapDrawable 组合下不会裁掉方形四角。
        setImageDrawable(CircleAvatarDrawable(bitmap))
        scaleType = ImageView.ScaleType.FIT_XY
        background = null
        return
    }
    when (fallback) {
        CompanionAvatarFallback.APP_LOGO -> {
            val logo = runCatching {
                BitmapFactory.decodeResource(context.resources, R.drawable.app_logo)
            }.getOrNull()
            if (logo != null) {
                setImageDrawable(CircleAvatarDrawable(logo))
                scaleType = ImageView.ScaleType.FIT_XY
                background = null
            } else {
                setImageResource(R.drawable.app_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
        }
        CompanionAvatarFallback.ACCENT_CIRCLE -> {
            setImageDrawable(null)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ThemeSettings.tokens(context).accent.base)
            }
        }
    }
}

/** 把方形头像按中心裁成圆形；不依赖 View 的 outline 裁剪，兼容性更稳。 */
private class CircleAvatarDrawable(private val bitmap: Bitmap) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also {
        paint.shader = it
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val side = minOf(b.width(), b.height()).toFloat()
        if (side <= 0f) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val scale = side / minOf(bitmap.width, bitmap.height).toFloat()
        matrix.setScale(scale, scale)
        matrix.postTranslate(cx - bitmap.width * scale / 2f, cy - bitmap.height * scale / 2f)
        shader.setLocalMatrix(matrix)
        canvas.drawCircle(cx, cy, side / 2f, paint)
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        paint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
