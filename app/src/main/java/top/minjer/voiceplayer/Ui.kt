package top.minjer.voiceplayer

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

internal const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
internal val ink = Color.rgb(28, 30, 33)
internal val paper = Color.rgb(252, 252, 251)
internal val muted = Color.rgb(104, 108, 114)
internal val linkBlue = Color.rgb(16, 112, 179)
internal val selectedRow = Color.rgb(241, 244, 247)

internal fun Context.dp(n: Int) = (n * resources.displayMetrics.density).roundToInt()
internal fun View.pad(x: Int, y: Int = 0) = setPadding(context.dp(x), context.dp(y), context.dp(x), context.dp(y))
internal fun Context.round(color: Int, radius: Int) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radius).toFloat()
}

internal fun Context.row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
internal fun Context.column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

internal fun LinearLayout.put(child: View, w: Int = MATCH, h: Int = WRAP, weight: Float = 0f) {
    addView(child, LinearLayout.LayoutParams(w, h, weight))
}

internal fun LinearLayout.gap(height: Int) = put(Space(context), 1, context.dp(height))

internal fun Context.label(value: String, size: Int, color: Int = ink, bold: Boolean = false) =
    TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
        gravity = Gravity.CENTER_VERTICAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

internal fun Context.icon(id: Int, color: Int) = ImageView(this).apply {
    setImageResource(id)
    setColorFilter(color)
    scaleType = ImageView.ScaleType.FIT_CENTER
}

internal fun View.action(name: String, onTap: () -> Unit) {
    contentDescription = name
    isFocusable = true
    pressFeedback(if (this is ImageView || this is FrameLayout) .92f else .975f)
    foreground = RippleDrawable(ColorStateList.valueOf(0x26898989), null, context.round(Color.WHITE, 24))
    setOnClickListener { onTap() }
}

internal fun Context.iconButton(id: Int, title: String, color: Int = ink, padding: Int = 11, tap: () -> Unit) =
    icon(id, color).apply {
        pad(padding, padding)
        action(title, tap)
    }

internal fun Context.art(radius: Int) = ImageView(this).apply {
    background = round(0x19000000, radius)
    clipToOutline = true
    scaleType = ImageView.ScaleType.CENTER_CROP
}

internal fun formatTime(ms: Long): String {
    val s = ms.coerceAtLeast(0L) / 1000
    return if (s < 3600) String.format(Locale.ROOT, "%02d:%02d", s / 60, s % 60)
    else String.format(Locale.ROOT, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
}

// 书架复用缩略图。大封面仅由当前听书页持有，切书后即可释放。
internal class Artwork {
    private val images = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val worker = Executors.newSingleThreadExecutor()

    fun show(view: ImageView, file: File, thumbnail: Boolean = true, loaded: ((Bitmap) -> Unit)? = null) {
        val key = file.path
        view.tag = key
        val cached = images.get(key)
        view.setImageBitmap(cached)
        if (cached != null) {
            loaded?.invoke(cached)
            return
        }
        worker.execute {
            if (view.tag != key) return@execute
            val bitmap = images.get(key) ?: BitmapFactory.decodeFile(key) ?: return@execute
            if (thumbnail) images.put(key, bitmap)
            view.post {
                if (view.tag == key) {
                    view.setImageBitmap(bitmap)
                    loaded?.invoke(bitmap)
                }
            }
        }
    }

    fun forget(file: File) {
        worker.execute { images.remove(file.path) }
    }

    fun close() = worker.shutdownNow()
}
