package top.minjer.voiceplayer

import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ScaleDrawable
import android.view.Gravity
import android.view.View
import android.widget.*
import kotlin.math.min
import kotlin.math.roundToInt

internal class PlayerPage(private val a: MainActivity, private val book: Book) {
    private val play = a.playback
    private val wide = a.resources.configuration.run { screenWidthDp > screenHeightDp }
    private val compact = a.resources.configuration.screenHeightDp < 710
    private val chapter = a.label("", 15, muted)
    private val count = a.label("", 13, muted)
    private val elapsed = a.label("", 13, muted)
    private val total = a.label("", 13, muted)
    private val seek = SeekBar(a)
    private val toggle = a.icon(R.drawable.ic_play, Color.WHITE)
    private val back = a.iconButton(R.drawable.ic_skip_back, "上一章") { play.select(play.index - 1) }
    private val next = a.iconButton(R.drawable.ic_skip_forward, "下一章") { play.select(play.index + 1) }
    private val speed = a.label("", 16, ink, true)
    private val timer = a.label("定时", 14, muted)
    private val state = a.label("", 15, ink, true)
    private val album = Album(a, book)
    val cover: ImageView get() = album.sleeve
    private var seeking = false
    private var currentIndex = -1
    private var playing: Boolean? = null
    private var lastSecond = -1L
    private var length = -1L

    val view = a.column().apply {
        setBackgroundColor(paper)
        put(a.row().apply {
            pad(10)
            put(a.iconButton(R.drawable.ic_chevron_down, "返回书架", padding = 9) { a.showShelf() },
                a.dp(48), a.dp(48))
            state.gravity = Gravity.CENTER
            put(state, 0, WRAP, 1f)
            put(a.iconButton(R.drawable.ic_image, "更换封面", padding = 13) { a.changeCover(book) },
                a.dp(48), a.dp(48))
        }, MATCH, a.dp(if (compact) 50 else 62))

        val panel = controls()
        if (wide) {
            put(a.row().apply {
                put(album, 0, MATCH, .92f)
                put(ScrollView(a).apply { isFillViewport = true; addView(panel) }, 0, MATCH, 1.08f)
            }, MATCH, 0, 1f)
        } else {
            put(album, MATCH, 0, 1f)
            put(panel)
        }
    }

    private fun controls() = a.column().apply {
        gravity = Gravity.CENTER
        pad(if (wide) 14 else 23)
        put(a.column().apply {
            pad(6)
            put(a.label(book.title, if (compact) 22 else 25, ink, true).apply { maxLines = 2 })
            gap(7)
            put(a.row().apply {
                put(chapter, 0, WRAP, 1f)
                count.setPadding(a.dp(14), 0, 0, 0)
                put(count, WRAP)
                setOnClickListener { a.chapters(book) }
            })
        })
        gap(if (compact) 9 else 23)
        put(slider(), MATCH, a.dp(36))
        put(a.row().apply {
            pad(6)
            put(elapsed, 0, WRAP, 1f)
            put(total, WRAP)
        })
        gap(if (compact) 12 else 27)
        val size = a.dp(if (compact) 68 else 78)
        put(a.row().apply {
            gravity = Gravity.CENTER
            put(back, a.dp(46), a.dp(46))
            put(jump(false), 0, a.dp(52), 1f)
            toggle.apply {
                background = a.round(ink, 50)
                pad(if (compact) 17 else 20, if (compact) 17 else 20)
                action("播放") { play.toggle() }
            }
            put(toggle, size, size)
            put(jump(true), 0, a.dp(52), 1f)
            put(next, a.dp(46), a.dp(46))
        })
        gap(if (compact) 16 else 32)
        put(a.row().apply {
            val height = a.dp(50)
            put(tool(a.icon(R.drawable.ic_moon, ink), timer, "定时关闭") { a.timer() }, 0, height, 1f)
            put(tool(speed, a.label("倍速", 14, muted), "倍速") { a.speeds() }, 0, height, 1f)
            put(tool(a.icon(R.drawable.ic_list_music, ink), a.label("章节", 14, muted), "章节") {
                a.chapters(book)
            }, 0, height, 1f)
        })
        gap(if (compact) 12 else 28)
    }

    private fun tool(symbol: View, title: TextView, name: String, click: () -> Unit) = a.row().apply {
        gravity = Gravity.CENTER
        put(symbol, if (symbol is TextView) WRAP else a.dp(21), a.dp(22))
        title.setPadding(a.dp(6), 0, 0, 0)
        put(title, WRAP)
        action(name, click)
    }

    private fun jump(forward: Boolean) = FrameLayout(a).apply {
        val glyph = if (forward) R.drawable.ic_rotate_cw else R.drawable.ic_rotate_ccw
        addView(a.icon(glyph, ink), FrameLayout.LayoutParams(a.dp(35), a.dp(35), Gravity.CENTER))
        addView(a.label("15", 11, ink, true), FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        action(if (forward) "快进 15 秒" else "快退 15 秒") {
            play.skip(if (forward) 15000L else -15000L)
        }
    }

    private fun slider() = seek.apply {
        contentDescription = "播放进度"
        max = 10000
        pad(7)
        splitTrack = false
        val track = a.round(0x2012151B, 3)
        val fill = ScaleDrawable(a.round(ink, 3), Gravity.START, 1f, -1f)
        progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
            for (i in 0..1) {
                setLayerHeight(i, a.dp(4))
                setLayerGravity(i, Gravity.CENTER_VERTICAL or Gravity.FILL_HORIZONTAL)
            }
        }
        thumb = a.round(ink, 7).apply { setSize(a.dp(13), a.dp(13)) }
        thumbOffset = a.dp(6)
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (!fromUser) return
                val pos = value * play.durationMs / max
                elapsed.text = formatTime(pos)
                if (!seeking) play.seek(pos)
            }
            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                lastSecond = -1L
                play.seek(bar.progress * play.durationMs / max)
            }
        })
    }

    fun update() {
        val i = play.index
        if (currentIndex != i) {
            if (currentIndex >= 0) chapter.chapterMotion(i > currentIndex)
            currentIndex = i
            val track = book.chapters[i]
            count.text = if (book.chapters.size > 1) "${i + 1} / ${book.chapters.size}" else ""
            chapter.text = if (book.chapters.size == 1 && track.title == book.title) "全 1 章"
                else track.title
            back.isEnabled = i > 0
            next.isEnabled = i < book.chapters.lastIndex
            back.alpha = if (back.isEnabled) 1f else .35f
            next.alpha = if (next.isEnabled) 1f else .35f
        }
        if (playing != play.playing) {
            playing = play.playing
            toggle.setImageResource(if (play.playing) R.drawable.ic_pause else R.drawable.ic_play)
            toggle.contentDescription = if (play.playing) "暂停" else "播放"
            state.text = if (play.playing) "正在播放" else "听书"
        }
        val time = play.positionMs
        val duration = play.durationMs
        if (!seeking) {
            if (time / 1000 != lastSecond) {
                elapsed.text = formatTime(time)
                lastSecond = time / 1000
            }
            if (duration > 0) seek.progress = (time * seek.max / duration).toInt()
        }
        if (duration != length) {
            length = duration
            total.text = formatTime(duration)
        }
        val rate = "${play.speed}×"
        if (speed.text != rate) speed.text = rate
        val remaining = play.timerRemainingMs
        val text = if (remaining > 0) formatTime(remaining + 999) else "定时"
        if (timer.text != text) timer.text = text
    }
}

// 静态唱片高光与细纹，避免播放期间持续重绘。
private class Album(a: MainActivity, book: Book) : FrameLayout(a) {
    private val disc = object : View(a) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            paint.shader = SweepGradient(w / 2f, h / 2f, intArrayOf(
                0xFF0A0B0C.toInt(), 0xFF353438.toInt(), 0xFF0F1011.toInt(),
                0xFF080809.toInt(), 0xFF4B4B4D.toInt(), 0xFF0A0B0C.toInt()
            ), floatArrayOf(0f, .055f, .13f, .8f, .925f, 1f))
        }
        private val groove = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x55CCCCCC
            style = Paint.Style.STROKE
            strokeWidth = .75f
        }
        override fun onDraw(c: Canvas) {
            val r = width / 2f
            c.drawCircle(r, r, r, paint)
            for (ring in 0..30) c.drawCircle(r, r, r * (.765f + ring * .0076f), groove)
        }
    }
    val sleeve = a.art(11).apply {
        background = a.round(ink, 11)
        elevation = a.dp(13).toFloat()
        foreground = a.round(Color.TRANSPARENT, 11).apply { setStroke(1, 0x40FFFFFF) }
        a.covers.show(this, book.cover, false) { picture ->
            this@Album.background = surround(picture, book.color)
        }
    }

    // 仅在封面附近模拟印刷品的反光。取样一次，控件与文字始终留在白底上。
    private fun surround(picture: Bitmap, dominant: Int): LayerDrawable {
        val sample = Bitmap.createScaledBitmap(picture, 5, 5, true)
        val light = Bitmap.createBitmap(5, 5, Bitmap.Config.ARGB_8888)
        val hsv = FloatArray(3)
        for (y in 0..4) for (x in 0..4) {
            Color.colorToHSV(if (x == 2) dominant else sample.getPixel(x,y), hsv)
            val soft = hsv[0] in 65f..185f || hsv[0] in 235f..310f || hsv[0] in 5f..24f
            hsv[1] *= if (soft) .025f else .22f
            hsv[2] = .945f + hsv[2] * .055f
            light.setPixel(x, y, Color.HSVToColor(hsv))
        }
        if (sample !== picture) sample.recycle()
        return LayerDrawable(arrayOf(
            BitmapDrawable(resources, light).apply { isFilterBitmap = true },
            GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(paper, Color.TRANSPARENT, Color.TRANSPARENT, paper))
        ))
    }

    init {
        addView(disc)
        addView(sleeve)
        clipChildren = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val side = min((width * .738f).roundToInt(), height - context.dp(34)).coerceAtLeast(0)
        val size = MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY)
        val discSize = MeasureSpec.makeMeasureSpec((side * .95f).roundToInt(), MeasureSpec.EXACTLY)
        sleeve.measure(size, size)
        disc.measure(discSize, discSize)
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val side = sleeve.measuredWidth
        val dx = (side * .12f).roundToInt()
        val x = (width - side - dx) / 2
        val y = (height - side) / 2
        val d = disc.measuredWidth
        val edge = x + side + dx
        disc.layout(edge - d, (height - d) / 2, edge, (height + d) / 2)
        sleeve.layout(x, y, x + side, y + side)
    }
}
