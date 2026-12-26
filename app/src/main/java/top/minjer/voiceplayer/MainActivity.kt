package top.minjer.voiceplayer

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcelable
import android.view.View
import android.widget.ImageView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.IOException

class MainActivity : Activity() {
    private val library by lazy { Library(this) }
    private val main = Handler(Looper.getMainLooper())
    private val io = Library.io
    private lateinit var root: PageHost
    internal val covers = Artwork()
    internal val playback by lazy { Playback(this, ::refresh, ::message) }
    private var current: Book? = null
    private var player: PlayerPage? = null
    private var shelf: Shelf? = null
    private var shelfPosition: Parcelable? = null
    private var fromMiniPlayer = false
    private var restoring = true
    private var started = false
    private var showPlaying = false
    private var pickingFor: Book? = null
    private var listRequest = 0
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            main.postDelayed(this, if (playback.playing) 500 else 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            window.isNavigationBarContrastEnforced = false
        }
        root = PageHost(this)
        root.setOnApplyWindowInsetsListener { v, i ->
            v.setPadding(i.systemWindowInsetLeft, i.systemWindowInsetTop,
                i.systemWindowInsetRight, i.systemWindowInsetBottom)
            i
        }
        setContentView(root)
        // 页面可能在后台传书期间重建，不能清理正在上传的章节。
        if (TransferService.status == null) io.execute {
            try {
                library.clearIncoming()
            } catch (e: IOException) {
                main.post { if (!isDestroyed) message(e.message ?: "未能清理临时文件") }
            }
        }
        if (intent.action == TransferService.SHOW && TransferService.status != null) showTransfer()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, OnBackInvokedCallback { goBack() }
            )
        }
        val last = playback.lastBookId()
        if (last == null) {
            restoring = false
            showShelf()
        } else {
            io.execute {
                val book = library.load(last)
                main.post {
                    if (isDestroyed) return@post
                    restoring = false
                    if (book != null) open(book) else showShelf()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        started = true
        TransferService.onChanged = transferListener
        transferChanged()
        if (current != null) playback.connect()
        main.post(tick)
    }

    override fun onStop() {
        started = false
        if (TransferService.onChanged === transferListener) TransferService.onChanged = null
        root.finishMotion()
        main.removeCallbacks(tick)
        playback.disconnect()
        super.onStop()
    }

    override fun onDestroy() {
        receiver?.close()
        covers.close()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!restoring) {
            if (showPlaying) showPlayer() else showShelf()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == TransferService.SHOW) {
            if (TransferService.status != null) showTransfer()
        } else if (current != null && !showPlaying) showPlayer()
    }

    @Deprecated("API 26–32")
    override fun onBackPressed() = goBack()

    private fun goBack() {
        if (showPlaying) showShelf() else moveTaskToBack(true)
    }

    @Suppress("DEPRECATION")
    private fun display(view: View, origin: ImageView? = null, destination: () -> ImageView? = { null }) {
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
            View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        root.display(view, showPlaying, origin, destination)
    }

    internal fun open(book: Book, miniPlayer: Boolean = false) {
        val previous = shelf
        fromMiniPlayer = miniPlayer
        // 切书时播放器会在切换列表的过程中同步回调，先停止更新旧书界面。
        player = null
        shelf = null
        current = book
        if (started) playback.connect()
        playback.open(book)
        showPlayer(previous)
    }

    private fun showPlayer(previous: Shelf? = shelf) {
        val book = current ?: return
        if (previous != null) shelfPosition = previous.grid.onSaveInstanceState()
        listRequest++
        showPlaying = true
        shelf = null
        val page = PlayerPage(this, book)
        player = page
        val origin = previous?.coverFor(book, fromMiniPlayer)
        display(page.view, origin) { page.cover }
        refresh()
    }

    internal fun showShelf() {
        val request = ++listRequest
        showPlaying = false
        io.execute {
            val books = library.list()
            main.post {
                if (isDestroyed || request != listRequest) return@post
                val previous = player
                player = null
                val page = Shelf(this, books, current)
                shelf = page
                val book = current
                if (previous != null && book != null) {
                    shelfPosition?.let { page.grid.onRestoreInstanceState(it) }
                    display(page.view, previous.cover) { page.coverFor(book, fromMiniPlayer) }
                } else {
                    display(page.view)
                }
                refresh()
            }
        }
    }

    private fun refresh() {
        if (current == null || isDestroyed) return
        player?.update()
        shelf?.update()
    }

    private var receiver: TransferSheet? = null
    private var seenImport = TransferService.lastImportId
    private val transferListener = ::transferChanged

    internal fun transfer() {
        if (TransferService.status == null) {
            startForegroundService(Intent(this, TransferService::class.java))
            if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
            }
        }
        showTransfer()
    }

    private fun showTransfer() {
        if (receiver != null) return
        val sheet = TransferSheet(this)
        receiver = sheet
        sheet.show {
            if (receiver === sheet) receiver = null
        }
        TransferService.status?.let(sheet::update)
    }

    private fun transferChanged() {
        val status = TransferService.status
        shelf?.receiving(status != null)
        if (status == null) receiver?.close() else receiver?.update(status)
        // 后台收到多本书时，回到书架只刷新一次，不打断当前播放页。
        if (seenImport != TransferService.lastImportId) {
            seenImport = TransferService.lastImportId
            if (!showPlaying && !restoring) showShelf()
        }
    }

    internal fun deleteBook(book: Book, onDone: () -> Unit) {
        if (current?.id == book.id) {
            current = null
            playback.unload()
        }
        io.execute {
            val error = try {
                library.delete(book)
                null
            } catch (e: IOException) {
                e.message ?: "删除失败"
            }
            main.post {
                if (isDestroyed) return@post
                covers.forget(book.thumb)
                showShelf()
                onDone()
                if (error != null) message(error)
            }
        }
    }

    internal fun renameBook(book: Book, title: String, onDone: (Boolean) -> Unit) {
        io.execute {
            val updated = try {
                library.rename(book.id, title)
            } catch (_: IOException) {
                main.post { if (!isDestroyed) onDone(false) }
                return@execute
            }
            main.post {
                if (isDestroyed) return@post
                bookUpdated(updated)
                onDone(true)
            }
        }
    }

    private fun bookUpdated(updated: Book) {
        if (current?.id == updated.id) {
            current = updated
            playback.open(updated)
        }
        if (showPlaying) showPlayer() else showShelf()
    }

    internal fun changeCover(book: Book) {
        pickingFor = book
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }, 1)
    }

    @Deprecated("系统文件选择器")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val book = pickingFor ?: return
        pickingFor = null
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        io.execute {
            val updated = try {
                library.replaceCover(book, uri)
            } catch (_: IOException) {
                main.post { message("图片读取失败，请选择其他图片") }
                return@execute
            } catch (_: SecurityException) {
                main.post { message("无法访问这张图片") }
                return@execute
            }
            main.post {
                if (isDestroyed) return@post
                covers.forget(book.thumb)
                bookUpdated(updated)
            }
        }
    }

    internal fun message(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }
}
