package top.minjer.voiceplayer

import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

internal class Shelf(
    private val a: MainActivity,
    private val books: List<Book>,
    private val active: Book?
) {
    private val play = a.playback
    val grid = GridView(a)
    private val miniCover = a.art(7)
    private val transferLabel = a.label("", if (books.isEmpty()) 16 else 15,
        if (books.isEmpty()) Color.WHITE else ink, books.isEmpty())
    private val toggle = a.icon(R.drawable.ic_play, ink)
    private val subtitle = a.label("", 12, muted)
    private var playing: Boolean? = null
    private var chapter = -1
    private val columns = (a.resources.configuration.screenWidthDp / 164).coerceIn(2, 5)
    val view = a.column().apply {
        setBackgroundColor(paper)
        val empty = books.isEmpty()
        put(a.row().apply {
            pad(24)
            if (empty) {
                put(a.icon(R.drawable.ic_audio_lines, ink), a.dp(27), a.dp(27))
                put(a.label("VoicePlayer", 20, ink, true).apply { pad(8) })
            } else {
                put(a.label("我的书架", 27, ink, true), WRAP)
                put(a.label("${books.size} 本", 13, muted).apply {
                    setPadding(a.dp(10), a.dp(8), 0, 0)
                }, 0, WRAP, 1f)
                put(transferButton(false), WRAP, a.dp(44))
            }
        }, MATCH, a.dp(72))
        if (empty) {
            put(emptyShelf(), MATCH, 0, 1f)
        } else {
            grid.apply {
                numColumns = columns
                horizontalSpacing = a.dp(20)
                verticalSpacing = a.dp(16)
                stretchMode = GridView.STRETCH_COLUMN_WIDTH
                setPadding(a.dp(24), a.dp(4), a.dp(24), a.dp(16))
                clipToPadding = false
                isVerticalScrollBarEnabled = false
                selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                adapter = Covers()
                setOnItemClickListener { _, _, pos, _ -> a.open(books[pos]) }
                setOnItemLongClickListener { _, _, pos, _ -> a.bookOptions(books[pos]); true }
            }
            put(grid, MATCH, 0, 1f)
            if (active != null) put(miniPlayer(active))
        }
    }

    private fun transferButton(large: Boolean) = a.row().apply {
        gravity = Gravity.CENTER
        if (large) {
            background = a.round(ink, 30)
            pad(27)
        }
        put(a.icon(R.drawable.ic_wifi, if (large) Color.WHITE else linkBlue), a.dp(21), a.dp(21))
        transferLabel.setPadding(a.dp(7), 0, 0, 0)
        put(transferLabel, WRAP)
        action("局域网传书") { a.transfer() }
        receiving(TransferService.status != null)
    }

    fun receiving(enabled: Boolean) {
        transferLabel.text = when {
            enabled -> "接收中"
            books.isEmpty() -> "局域网传书"
            else -> "传书"
        }
        (transferLabel.parent as View).contentDescription = if (enabled) "接收中，查看传书地址" else "局域网传书"
    }

    fun coverFor(book: Book, miniPlayer: Boolean): ImageView? {
        val mini = miniCover.takeIf { active?.id == book.id }
        return if (miniPlayer) mini else grid.findViewWithTag<ImageView>(book.thumb.path) ?: mini
    }

    private fun emptyShelf() = ScrollView(a).apply {
        isFillViewport = true
        addView(a.column().apply {
            gravity = Gravity.CENTER
            val side = minOf(152, (a.resources.configuration.screenWidthDp * .4f).toInt())
            gap(12)
            put(FrameLayout(a).apply {
                clipChildren = false
                for ((i, idx) in listOf(3, 1, 2).withIndex()) {
                    val edge = a.dp(if (i == 2) side else side * 86 / 100)
                    val offset = intArrayOf(-1, 1, 0)[i]
                    val cover = a.art(9).apply {
                        setImageBitmap(a.assets.open("web/art/$idx.webp").use { BitmapFactory.decodeStream(it) })
                        background = a.round(ink, 9)
                        elevation = a.dp(if (offset == 0) 12 else 6).toFloat()
                        rotation = offset * 13f
                        translationX = offset * a.dp(side * 59 / 100).toFloat()
                        translationY = if (offset == 0) -a.dp(6).toFloat() else a.dp(7).toFloat()
                    }
                    addView(cover, FrameLayout.LayoutParams(edge, edge, Gravity.CENTER))
                }
            }, MATCH, a.dp(side + 48))
            gap(27)
            put(a.label("从第一本书开始", 24, ink, true), WRAP)
            gap(12)
            put(a.label("连接同一局域网，从电脑传入音频或视频", 14, muted), WRAP)
            gap(32)
            put(transferButton(true), WRAP, a.dp(53))
            gap(83)
        }, MATCH, WRAP)
    }

    private inner class Covers : BaseAdapter() {
        override fun getCount() = books.size
        override fun getItem(position: Int) = books[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, old: View?, parent: ViewGroup): View {
            val cell = old as? Cell ?: Cell()
            val book = books[position]
            cell.tile.layoutParams.height = grid.columnWidth
            cell.title.text = book.title
            cell.tag = book
            cell.details(book)
            a.covers.show(cell.cover, book.thumb)
            return cell
        }
    }

    private inner class Cell : LinearLayout(a) {
        val tile = FrameLayout(a)
        val cover = a.art(8)
        val title = a.label("", 16, ink, true)
        val meta = a.label("", 12, muted)
        val badge = a.icon(R.drawable.ic_audio_lines, Color.WHITE).apply {
            background = a.round(0xAB16191D.toInt(), 14)
            pad(5, 5)
        }

        init {
            orientation = VERTICAL
            pressFeedback(.97f)
            tile.addView(cover, MATCH, MATCH)
            tile.addView(badge, FrameLayout.LayoutParams(a.dp(27), a.dp(27), Gravity.TOP or Gravity.END)
                .apply { topMargin = a.dp(9); marginEnd = a.dp(9) })
            put(tile, MATCH, 0)
            gap(8)
            put(title)
            gap(4)
            put(meta)
        }

        private var lastIndex = -1
        private var before = 0L
        private var total = 0L
        private var boundId: String? = null

        fun details(book: Book) {
            val (i, pos) = play.progress(book.id)
            if (book.id != boundId || i != lastIndex) {
                boundId = book.id
                lastIndex = i
                before = (0 until i).sumOf { book.chapters[it].durationMs }
                total = book.chapters.sumOf { it.durationMs }
            }
            val now = active?.id == book.id
            badge.visibility = if (now) VISIBLE else GONE
            val n = book.chapters.size
            val time = if (now || i > 0 || pos > 0) {
                val percent = (100 * (before + pos) / total).coerceIn(0L, 100L)
                if (percent == 100L) "已听完" else "已听 $percent%"
            } else {
                val minutes = total / 60000
                when {
                    minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分"
                    minutes > 0 -> "$minutes 分钟"
                    else -> formatTime(total)
                }
            }
            val value = "$n 章  ·  $time"
            if (meta.text != value) meta.text = value
        }
    }

    private fun miniPlayer(book: Book) = a.column().apply {
        pad(14, 8)
        clipToPadding = false
        put(a.row().apply {
            pad(11)
            background = a.round(Color.WHITE, 18).apply { setStroke(1, 0x19000000) }
            elevation = a.dp(3).toFloat()
            action("回到听书页") { a.open(book, miniPlayer = true) }
            a.covers.show(miniCover, book.thumb)
            put(miniCover, a.dp(47), a.dp(47))
            put(a.column().apply {
                pad(12)
                put(a.label(book.title, 15, ink, true))
                gap(4)
                put(subtitle)
            }, 0, WRAP, 1f)
            toggle.background = a.round(Color.TRANSPARENT, 24).apply {
                setStroke((resources.displayMetrics.density * 1.5f).toInt(), ink)
            }
            toggle.pad(10, 10)
            toggle.action("播放") { play.toggle() }
            put(toggle, a.dp(44), a.dp(44))
            put(a.iconButton(R.drawable.ic_list_music, "章节", padding = 11) {
                a.chapters(book)
            }, a.dp(48), a.dp(48))
        }, MATCH, a.dp(64))
    }

    fun update() {
        val book = active ?: return
        if (playing != play.playing) {
            playing = play.playing
            toggle.setImageResource(if (play.playing) R.drawable.ic_pause else R.drawable.ic_play)
            toggle.contentDescription = if (play.playing) "暂停" else "播放"
        }
        if (chapter != play.index) {
            if (chapter >= 0) subtitle.chapterMotion(play.index > chapter)
            chapter = play.index
            subtitle.text = book.chapters[chapter].title
        }
        for (i in 0 until grid.childCount) {
            val cell = grid.getChildAt(i) as Cell
            if (cell.tag == book) cell.details(book)
        }
    }
}
