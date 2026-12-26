package top.minjer.voiceplayer

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.SharedPreferences
import android.net.Uri
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.io.IOException

private const val LOCAL_BIND = "top.minjer.voiceplayer.BIND_PLAYER"
private const val LAST_BOOK = "lastBook"
private const val SPEED = "speed"
private const val SAVE_INTERVAL_MS = 5_000L

private fun Context.playbackPrefs() = getSharedPreferences("playback", Context.MODE_PRIVATE)
private fun SharedPreferences.saved(id: String) =
    getInt("chapter:$id", 0) to getLong("position:$id", 0L)

// 在书籍目录清理前落盘。若进程中断，暂存目录仍能指明需要清理的记录。
internal fun Context.forgetProgress(id: String) {
    val prefs = playbackPrefs()
    val edit = prefs.edit().remove("chapter:$id").remove("position:$id")
    if (prefs.getString(LAST_BOOK, null) == id) edit.remove(LAST_BOOK)
    if (!edit.commit()) throw IOException("播放记录未清理，将在下次启动时重试")
}

/** Activity 只在可见时绑定，播放、计时和存档均由服务持有。 */
class Playback(
    context: Context,
    internal val onChange: () -> Unit,
    internal val onError: (String) -> Unit,
) : ServiceConnection {
    private val app = context.applicationContext
    private val prefs = app.playbackPrefs()
    private var bound = false
    private var service: PlaybackService? = null
    private var selected: Book? = null
    private val pending = mutableListOf<PlaybackService.() -> Unit>()
    private val player get() = service?.player
    private val book get() = service?.book ?: selected

    val bookId: String? get() = book?.id
    val index: Int get() = player?.currentMediaItemIndex ?: bookId?.let { prefs.saved(it).first } ?: 0
    val positionMs: Long get() = service?.positionMs ?: bookId?.let { prefs.saved(it).second } ?: 0L
    val durationMs: Long get() = player?.duration?.takeIf { it > 0L }
        ?: book?.chapters?.getOrNull(index)?.durationMs ?: 0L
    val playing: Boolean get() = service?.playing == true
    val speed: Float get() = player?.playbackParameters?.speed ?: prefs.getFloat(SPEED, 1f)
    val timerRemainingMs: Long get() = service?.timerRemainingMs ?: 0L

    fun lastBookId(): String? = bookId ?: prefs.getString(LAST_BOOK, null)

    fun progress(bookId: String): Pair<Int, Long> =
        if (bookId == this.bookId) index to positionMs else prefs.saved(bookId)

    fun connect() {
        if (bound) return
        val intent = Intent(app, PlaybackService::class.java).setAction(LOCAL_BIND)
        bound = app.bindService(intent, this, Context.BIND_AUTO_CREATE)
        if (!bound) onError("无法连接播放服务")
    }

    fun disconnect() {
        if (!bound) return
        if (service?.client === this) service?.client = null
        app.unbindService(this)
        bound = false
        service = null
        pending.clear()
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        val connected = (binder as PlaybackService.LocalBinder).service
        service = connected
        selected?.let(connected::open)
        connected.client = this
        pending.forEach { it(connected) }
        pending.clear()
        onChange()
    }

    override fun onServiceDisconnected(name: ComponentName) {
        service = null
    }

    fun open(book: Book) {
        selected = book
        service?.open(book)
    }

    fun unload() {
        selected = null
        pending.clear()
        service?.unload()
        disconnect()
    }

    // 冷启动时用户可能在服务连接完成前就点了播放。
    private fun control(action: PlaybackService.() -> Unit) {
        val connected = service
        if (connected == null) pending.add(action) else connected.action()
    }

    fun toggle() = control {
        if (playing) player.pause() else startAudio()
    }

    fun seek(positionMs: Long) = control { player.seekTo(positionMs) }

    fun skip(deltaMs: Long) = control {
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L)
        val duration = this@Playback.durationMs
        player.seekTo(if (duration > 0) target.coerceAtMost(duration) else target)
    }

    fun select(index: Int) = control {
        player.seekTo(index, 0L)
        startAudio()
    }

    fun setSpeed(speed: Float) = control { changeSpeed(speed) }
    fun setTimer(minutes: Int) = control { scheduleTimer(minutes) }
}

@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService(), Player.Listener {
    inner class LocalBinder : Binder() {
        val service get() = this@PlaybackService
    }

    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { playbackPrefs() }
    private lateinit var session: MediaSession
    internal lateinit var player: ExoPlayer
        private set
    internal var book: Book? = null
        private set
    internal var client: Playback? = null
    internal val playing get() = player.playWhenReady &&
        player.playbackState != Player.STATE_ENDED && player.playerError == null
    // 解码结束的位置与入库时读到的时长可能相差几毫秒。播完统一使用书架的末章时长。
    internal val positionMs: Long get() = if (player.playbackState == Player.STATE_ENDED) {
        book?.chapters?.last()?.durationMs ?: player.currentPosition
    } else player.currentPosition

    private var deadlineMs = 0L
    internal val timerRemainingMs get() = (deadlineMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
    private val expire = Runnable {
        deadlineMs = 0L
        player.pause()
        updateOffload()
        client?.onChange?.invoke()
    }
    private val checkpoint = object : Runnable {
        override fun run() {
            save()
            handler.postDelayed(this, SAVE_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        val audio = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
            .build()
        player = ExoPlayer.Builder(this)
            // 本地音频缓冲充足时，按剩余时长和倍速安排下一次处理，减少熄屏时的轮询。
            .experimentalSetDynamicSchedulingEnabled(true)
            .setAudioAttributes(audio, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(15_000L)
            .build()
        changeSpeed(prefs.getFloat(SPEED, 1f))
        player.addListener(this)
        val launch = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val activity = PendingIntent.getActivity(this, 0, launch, PendingIntent.FLAG_IMMUTABLE)
        session = MediaSession.Builder(this, player).setSessionActivity(activity).build()
        // 同进程通过 Binder 直接控制播放器，需要主动注册会话以接管前台通知。
        addSession(session)
    }

    override fun onBind(intent: Intent?): IBinder? {
        val remote = super.onBind(intent)
        return if (intent?.action == LOCAL_BIND) LocalBinder() else remote
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    internal fun open(next: Book) {
        if (book?.id == next.id) {
            // 改名或换封面时只替换通知所用的元数据，保留当前播放位置。
            if (book?.title != next.title || book?.thumb != next.thumb) {
                book = next
                player.replaceMediaItems(0, player.mediaItemCount, next.mediaItems())
            }
            return
        }
        player.pause()
        save()
        val (index, position) = prefs.saved(next.id)
        book = next
        // 先恢复播放列表与时间，用户按下播放时才分配解码缓冲。
        player.setMediaItems(next.mediaItems(), index, position)
        save()
    }

    internal fun unload() {
        // 清空播放列表会触发保存回调，先解绑书籍，避免删除后写回旧进度。
        player.pause()
        book = null
        scheduleTimer(0)
        player.stop()
        player.clearMediaItems()
        stopSelf()
    }

    private fun Book.mediaItems(): List<MediaItem> {
        val artwork = Uri.fromFile(thumb)
        return chapters.mapIndexed { i, chapter ->
            val metadata = MediaMetadata.Builder()
                .setTitle(chapter.title)
                .setArtist(title)
                .setArtworkUri(artwork)
                .build()
            MediaItem.Builder()
                .setMediaId("$id:$i")
                .setUri(Uri.fromFile(chapter.file))
                .setMediaMetadata(metadata)
                .build()
        }
    }

    internal fun startAudio() {
        val chapters = book?.chapters ?: return
        val restoredEnd = player.playbackState == Player.STATE_IDLE &&
            player.currentMediaItemIndex == chapters.lastIndex && positionMs >= chapters.last().durationMs
        if (player.playbackState == Player.STATE_ENDED || restoredEnd) player.seekTo(0, 0L)
        if (player.playbackState == Player.STATE_IDLE) player.prepare()
        player.play()
    }

    internal fun changeSpeed(speed: Float) {
        updateOffload(speed)
        player.setPlaybackSpeed(speed)
    }

    private fun updateOffload(speed: Float = player.playbackParameters.speed) {
        // 设备支持时让音频硬件接管常速播放。倍速用软件处理，定时期间保持唤醒以准时暂停。
        val mode = if (speed == 1f && deadlineMs == 0L) {
            AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
        } else AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
        val params = player.trackSelectionParameters
        if (params.audioOffloadPreferences.audioOffloadMode == mode) return
        player.trackSelectionParameters = params.buildUpon()
            .setAudioOffloadPreferences(AudioOffloadPreferences.Builder().setAudioOffloadMode(mode).build())
            .build()
    }

    internal fun scheduleTimer(minutes: Int) {
        handler.removeCallbacks(expire)
        val delay = minutes * 60_000L
        deadlineMs = if (minutes == 0) 0L else SystemClock.elapsedRealtime() + delay
        updateOffload()
        if (minutes > 0) handler.postDelayed(expire, delay)
        client?.onChange?.invoke()
    }

    private fun save() {
        val id = book?.id ?: return
        prefs.edit()
            .putString(LAST_BOOK, id)
            .putInt("chapter:$id", player.currentMediaItemIndex)
            .putLong("position:$id", positionMs)
            .apply()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) {
            handler.removeCallbacks(checkpoint)
            if (player.isPlaying) handler.postDelayed(checkpoint, SAVE_INTERVAL_MS)
        }
        if (events.containsAny(
                Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION,
                Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED
            )
        ) save()
        if (events.contains(Player.EVENT_PLAYBACK_PARAMETERS_CHANGED)) {
            prefs.edit().putFloat(SPEED, player.playbackParameters.speed).apply()
        }
        client?.onChange?.invoke()
    }

    override fun onPlayerError(error: PlaybackException) {
        client?.onError?.invoke("无法播放第 ${player.currentMediaItemIndex + 1} 章，请检查音频格式")
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
        save()
    }

    override fun onDestroy() {
        save()
        handler.removeCallbacksAndMessages(null)
        player.removeListener(this)
        session.release()
        player.release()
        super.onDestroy()
    }
}
