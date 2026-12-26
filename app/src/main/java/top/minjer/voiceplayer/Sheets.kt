package top.minjer.voiceplayer

import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.*

private class Sheet(val a: MainActivity, title: String, collapsible: Boolean = false) : Dialog(a) {
    private val close = if (collapsible) a.iconButton(R.drawable.ic_chevron_down, "收起", muted, 10) { dismiss() }
        else a.iconButton(R.drawable.ic_x, "关闭", muted, 12) { dismiss() }
    val body = a.column().apply {
        background = a.round(paper, 23)
        pad(20, 17)
        put(a.row().apply {
            put(a.label(title, 21, ink, true), 0, WRAP, 1f)
            put(close, a.dp(44), a.dp(44))
        })
        gap(10)
    }

    fun setLocked(locked: Boolean) {
        setCancelable(!locked)
        close.isEnabled = !locked
    }

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(body)
        window!!.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.44f)
            setGravity(Gravity.BOTTOM)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) setWindowAnimations(R.style.SheetMotion)
            else setWindowAnimations(0)
            setLayout(minOf(a.resources.displayMetrics.widthPixels, a.dp(520)), WRAP)
        }
    }
}

internal fun MainActivity.bookOptions(book: Book) {
    val items = listOf("更换封面", "更换标题", "删除书籍")
    choices(book.title, items.size, -1, { items[it] }) {
        when (it) {
            0 -> changeCover(book)
            1 -> editTitle(book)
            2 -> confirmDelete(book)
        }
    }
}

private fun MainActivity.editTitle(book: Book) {
    val sheet = Sheet(this, "更换标题")
    val input = EditText(this).apply {
        hint = "书名"
        setSingleLine(true)
        imeOptions = EditorInfo.IME_ACTION_DONE
        textSize = 17f
        setTextColor(ink)
        setHintTextColor(muted)
        background = round(selectedRow, 12)
        pad(14, 13)
        setText(book.title)
        setSelectAllOnFocus(true)
    }
    val save = label("保存", 16, Color.WHITE, true).apply {
        gravity = Gravity.CENTER
        background = round(ink, 25)
    }
    fun saving(busy: Boolean) {
        sheet.setLocked(busy)
        input.isEnabled = !busy
        save.isEnabled = !busy
        save.text = if (busy) "正在保存…" else "保存"
    }
    save.action("保存") {
        val title = input.text.toString().trim()
        when {
            title.isEmpty() -> input.error = "请输入书名"
            title.length > 256 -> input.error = "书名最多 256 个字符"
            title == book.title -> sheet.dismiss()
            else -> {
                saving(true)
                renameBook(book, title) { saved ->
                    if (saved) sheet.dismiss() else {
                        saving(false)
                        input.requestFocus()
                        input.error = "未能保存书名，请重试"
                    }
                }
            }
        }
    }
    input.setOnEditorActionListener { _, action, _ ->
        action == EditorInfo.IME_ACTION_DONE && save.isEnabled && save.performClick()
    }
    sheet.body.apply {
        put(input)
        gap(20)
        put(save, MATCH, dp(50))
        gap(7)
    }
    input.requestFocus()
    sheet.window!!.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    sheet.show()
}

private fun MainActivity.confirmDelete(book: Book) {
    val sheet = Sheet(this, "删除这本书？")
    sheet.body.apply {
        put(row().apply {
            put(art(8).also { covers.show(it, book.thumb) }, dp(56), dp(56))
            put(column().apply {
                pad(12)
                put(label(book.title, 16, ink, true).apply { maxLines = 2 })
                gap(5)
                put(label("共 ${book.chapters.size} 章", 13, muted))
            }, 0, WRAP, 1f)
        })
        gap(16)
        put(label("手机上的音频、封面和播放进度将一起删除，无法恢复。电脑原文件会保留。", 14, muted)
            .apply { maxLines = 4; setLineSpacing(dp(4).toFloat(), 1f) })
        gap(24)
        put(row().apply {
            val cancel = label("取消", 16, ink, true).apply {
                gravity = Gravity.CENTER
                background = round(selectedRow, 25)
                action("取消") { sheet.dismiss() }
            }
            put(cancel, 0, dp(50), 1f)
            put(Space(context), dp(12), 1)
            put(label("确认删除", 16, Color.WHITE, true).apply {
                gravity = Gravity.CENTER
                background = round(Color.rgb(175, 40, 58), 25)
                action("确认删除") {
                    sheet.setLocked(true)
                    cancel.isEnabled = false
                    isEnabled = false
                    text = "正在删除…"
                    deleteBook(book) { sheet.dismiss() }
                }
            }, 0, dp(50), 1f)
        })
        gap(7)
    }
    sheet.show()
}

private fun MainActivity.choices(title: String, count: Int, selected: Int, name: (Int) -> String,
                                 value: (Int) -> String = { "" }, onPick: (Int) -> Unit) {
    val sheet = Sheet(this, title)
    val list = ListView(this).apply {
        divider = null
        adapter = object : BaseAdapter() {
            override fun getCount() = count
            override fun getItem(pos: Int) = name(pos)
            override fun getItemId(pos: Int) = pos.toLong()
            override fun getView(pos: Int, old: View?, parent: ViewGroup): View {
                val on = pos == selected
                val line = old as? LinearLayout ?: row().apply {
                    layoutParams = AbsListView.LayoutParams(MATCH, dp(54))
                    pad(12)
                    put(label("", 16), 0, WRAP, 1f)
                    put(label("", 13, muted).apply { pad(6) }, WRAP)
                    put(icon(R.drawable.ic_check, linkBlue), dp(20), dp(20))
                }
                (line.getChildAt(0) as TextView).apply {
                    text = name(pos)
                    typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                }
                (line.getChildAt(1) as TextView).text = value(pos)
                line.getChildAt(2).visibility = if (on) View.VISIBLE else View.INVISIBLE
                line.background = if (on) round(selectedRow, 10) else null
                return line
            }
        }
        setOnItemClickListener { _, _, index, _ -> sheet.dismiss(); onPick(index) }
        if (selected > 0) setSelection((selected - 2).coerceAtLeast(0))
    }
    val height = minOf(count * dp(54), (resources.displayMetrics.heightPixels * .57).toInt())
    sheet.body.put(list, MATCH, height)
    sheet.show()
}

internal fun MainActivity.chapters(book: Book) {
    val tracks = book.chapters
    choices("章节  ·  ${tracks.size}", tracks.size, playback.index, { tracks[it].title },
        { formatTime(tracks[it].durationMs) }) { playback.select(it) }
}

internal fun MainActivity.speeds() {
    val speeds = listOf(.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
    choices("播放速度", speeds.size, speeds.indexOf(playback.speed), { "${speeds[it]}×" }) {
        playback.setSpeed(speeds[it])
    }
}

internal fun MainActivity.timer() {
    val times = listOf(0, 10, 15, 30, 45, 60)
    val left = playback.timerRemainingMs
    choices(if (left == 0L) "定时关闭" else "剩余  ${formatTime(left)}",
        times.size, if (left == 0L) 0 else -1,
        { if (it == 0) "关闭定时" else "${times[it]} 分钟" }) {
        playback.setTimer(times[it])
    }
}

internal class TransferSheet(private val a: MainActivity) {
    private val sheet = Sheet(a, "局域网传书", collapsible = true)
    private val address = a.label("正在开启接收…", 17, linkBlue, true)
    private val status = a.label("收起或切到后台后仍可接收", 14, muted)

    fun show(onClosed: () -> Unit) {
        sheet.body.apply {
            put(a.label("电脑连接同一局域网后，用浏览器打开", 15, muted))
            gap(16)
            address.apply {
                gravity = Gravity.CENTER
                typeface = Typeface.MONOSPACE
                background = a.round(selectedRow, 12)
                setAutoSizeTextTypeUniformWithConfiguration(12, 18, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
                pad(8)
                setTextIsSelectable(true)
            }
            put(address, MATCH, a.dp(66))
            gap(18)
            put(a.row().apply {
                put(a.icon(R.drawable.ic_laptop, muted), a.dp(19), a.dp(19))
                status.pad(8)
                put(status)
            })
            gap(23)
            put(a.row().apply {
                put(a.label("结束接收", 16, ink, true).apply {
                    gravity = Gravity.CENTER
                    background = a.round(selectedRow, 25)
                    action("结束接收") {
                        a.stopService(Intent(a, TransferService::class.java))
                        close()
                    }
                }, 0, a.dp(50), 1f)
                put(Space(context), a.dp(12), 1)
                put(a.label("收起", 16, Color.WHITE, true).apply {
                    gravity = Gravity.CENTER
                    background = a.round(ink, 25)
                    action("收起") { close() }
                }, 0, a.dp(50), 1f)
            })
            gap(7)
        }
        sheet.setOnDismissListener { onClosed() }
        sheet.show()
    }

    fun close() = sheet.dismiss()

    fun update(session: TransferStatus) {
        session.address?.let { address.text = it }
        if (session.count > 0) status.text = "已接收 ${session.count} 本  ·  ${session.lastTitle}"
    }
}
