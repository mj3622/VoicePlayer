package top.minjer.voiceplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.roundToInt

data class Chapter(val title: String, val file: File, val durationMs: Long)

data class Book(
    val id: String,
    val title: String,
    val cover: File,
    val thumb: File,
    val color: Int,
    val chapters: List<Chapter>
)

internal class IncomingBook(val id: String, val title: String, val dir: File) {
    val chapters = mutableListOf<Chapter>()
    val artwork = File(dir, "source.jpg")
}

class Library(context: Context) {
    internal companion object {
        // 服务比页面活得久，启停接收和清理暂存目录仍需在同一队列中串行执行。
        val io = Executors.newSingleThreadExecutor()
    }

    private val app = context.applicationContext
    private val resolver = app.contentResolver
    private val root = File(context.filesDir, "books")
    private val incoming = File(root, ".incoming")

    fun load(id: String): Book? {
        val dir = File(root, id)
        val manifest = File(dir, "book.json")
        if (!manifest.isFile) return null
        val json = JSONObject(manifest.readText())
        val art = json.getString("art")
        val tracks = json.getJSONArray("chapters")
        return Book(
            id, json.getString("title"), File(dir, "$art.jpg"), File(dir, "$art-thumb.jpg"),
            json.getInt("color"), List(tracks.length()) { i ->
                val track = tracks.getJSONObject(i)
                Chapter(track.getString("title"), File(dir, track.getString("file")), track.getLong("durationMs"))
            }
        )
    }

    fun list(): List<Book> = root.list().orEmpty()
        .filterNot { it.startsWith('.') }
        .sortedDescending()
        .mapNotNull(::load)

    internal fun clearIncoming() {
        for (dir in incoming.listFiles().orEmpty()) clearStaged(dir)
    }

    internal fun delete(book: Book) {
        // 先原子移出书架，强停后也不会读到只剩部分章节的书。
        val staged = File(incoming, book.id)
        if ((!incoming.isDirectory && !incoming.mkdirs()) || !File(root, book.id).renameTo(staged)) {
            throw IOException("未能删除书籍，请重试")
        }
        clearStaged(staged)
    }

    private fun clearStaged(dir: File) {
        app.forgetProgress(dir.name)
        if (!dir.deleteRecursively()) throw IOException("文件未清理完，将在下次启动时重试")
    }

    internal fun begin(title: String): IncomingBook {
        // 目录名保留首次导入顺序，改名和换封面都不会改变书架位置。
        val id = "${System.currentTimeMillis()}-${UUID.randomUUID()}"
        val dir = File(incoming, id)
        if (!dir.mkdirs()) throw IOException("无法创建导入目录")
        return IncomingBook(id, title, dir)
    }

    internal fun publish(draft: IncomingBook): Book {
        require(draft.chapters.isNotEmpty()) { "这本书还没有可播放的章节" }
        require(draft.artwork.isFile) { "请先选择封面" }
        val book = withCover(draft.dir, draft.id, draft.title, draft.chapters, Uri.fromFile(draft.artwork))
        if (!draft.artwork.delete()) throw IOException("无法清理临时封面")
        // 完整的目录一次移入书架，播放和浏览始终只看得到已完成的书。
        val dir = File(root, book.id)
        if (!draft.dir.renameTo(dir)) throw IOException("无法保存书籍")
        return book.copy(
            cover = File(dir, book.cover.name),
            thumb = File(dir, book.thumb.name),
            chapters = book.chapters.map { it.copy(file = File(dir, it.file.name)) }
        )
    }

    internal fun rename(id: String, title: String): Book {
        // 选图后的封面写入也在 IO 队列中，使用刚落盘的版本，避免改名时写回旧图路径。
        val book = load(id) ?: throw IOException("未找到书籍")
        return book.copy(title = title).also(::saveManifest)
    }

    fun replaceCover(book: Book, uri: Uri): Book {
        val updated = withCover(File(root, book.id), book.id, book.title, book.chapters, uri)
        book.cover.delete()
        book.thumb.delete()
        return updated
    }

    private fun withCover(dir: File, id: String, title: String, chapters: List<Chapter>, uri: Uri): Book {
        // 浏览器已按取景框导出方图。手机直接换图时取居中的正方形。
        val raw = decodeCover(uri)
        val edge = minOf(raw.width, raw.height)
        val source = Bitmap.createBitmap(raw, (raw.width - edge) / 2, (raw.height - edge) / 2, edge, edge)
        if (source !== raw) raw.recycle()
        val color = representativeColor(source)
        val art = UUID.randomUUID().toString()
        val book = Book(
            id, title, File(dir, "$art.jpg"), File(dir, "$art-thumb.jpg"), color, chapters
        )
        var saved = false
        try {
            renderCover(source, color, 960, book.cover)
            renderCover(source, color, 384, book.thumb)
            saveManifest(book)
            saved = true
            return book
        } finally {
            source.recycle()
            if (!saved) {
                book.cover.delete()
                book.thumb.delete()
            }
        }
    }

    private fun saveManifest(book: Book) {
        val tracks = JSONArray()
        for (chapter in book.chapters) {
            tracks.put(JSONObject().put("title", chapter.title).put("file", chapter.file.name)
                .put("durationMs", chapter.durationMs))
        }
        val dir = book.cover.parentFile
        val tmp = File(dir, "book.json.tmp")
        try {
            // 改名和换封面共用原子替换，写入失败时保留旧书籍信息。
            tmp.writeText(JSONObject().put("title", book.title).put("art", book.cover.nameWithoutExtension)
                .put("color", book.color).put("chapters", tracks).toString())
            if (!tmp.renameTo(File(dir, "book.json"))) throw IOException("无法保存书籍信息")
        } catch (e: IOException) {
            tmp.delete()
            throw e
        }
    }

    private fun decodeCover(uri: Uri): Bitmap {
        if (Build.VERSION.SDK_INT >= 28) {
            val input = ImageDecoder.createSource(resolver, uri)
            return ImageDecoder.decodeBitmap(input) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val edge = maxOf(w, h)
                if (edge > 960) decoder.setTargetSize(
                    (w * 960f / edge).roundToInt().coerceAtLeast(1),
                    (h * 960f / edge).roundToInt().coerceAtLeast(1)
                )
            }
        }
        val options = BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            inSampleSize = 1
        }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 1920) options.inSampleSize *= 2
        return resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
            ?: throw IOException("无法读取封面图片")
    }

    private fun renderCover(source: Bitmap, color: Int, maxEdge: Int, file: File) {
        val side = minOf(source.width, maxEdge)
        val image = if (side == source.width && !source.hasAlpha()) source else {
            val bitmap = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.drawColor(color)
            canvas.drawBitmap(source, null, Rect(0, 0, side, side), Paint(Paint.FILTER_BITMAP_FLAG))
            bitmap
        }
        try {
            file.outputStream().buffered().use {
                if (!image.compress(Bitmap.CompressFormat.JPEG, 92, it)) throw IOException("封面保存失败")
            }
        } finally {
            if (image !== source) image.recycle()
        }
    }

    // 在小图上按相近颜色计数，降低大面积黑白边框对取色的影响。
    private fun representativeColor(source: Bitmap): Int {
        val sample = Bitmap.createScaledBitmap(source, 32, 32, true)
        val pixels = IntArray(32 * 32)
        sample.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        if (sample !== source) sample.recycle()
        val scores = IntArray(512)
        var best = 0
        var color = Color.rgb(144, 151, 159)
        for (pixel in pixels) {
            if (Color.alpha(pixel) < 128) continue
            val r = Color.red(pixel)
            val g = Color.green(pixel)
            val b = Color.blue(pixel)
            val bucket = (r shr 5) * 64 + (g shr 5) * 8 + (b shr 5)
            scores[bucket] += 12 + maxOf(r, g, b) - minOf(r, g, b)
            if (scores[bucket] > best) {
                best = scores[bucket]
                color = Color.rgb(r, g, b)
            }
        }
        return color
    }
}
