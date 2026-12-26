package top.minjer.voiceplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import java.io.IOException

internal data class TransferStatus(val address: String? = null, val count: Int = 0, val lastTitle: String? = null)

class TransferService : Service() {
    internal companion object {
        const val SHOW = "top.minjer.voiceplayer.SHOW_TRANSFER"
        private const val END = "top.minjer.voiceplayer.END_TRANSFER"
        private const val CHANNEL = "lan_transfer"
        private const val NOTICE = 2002

        // 服务与页面同进程。仅在主线程发布状态，地址不落盘，页面退到后台时解除订阅。
        var status: TransferStatus? = null
            private set
        var lastImportId: String? = null
            private set
        var onChanged: (() -> Unit)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var server: TransferServer? = null

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == END) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null) return START_NOT_STICKY

        startForeground(NOTICE, notification())
        val receiver = TransferServer(this) { book ->
            main.post {
                lastImportId = book.id
                if (server != null) status = status?.let { it.copy(count = it.count + 1, lastTitle = book.title) }
                onChanged?.invoke()
            }
        }
        server = receiver
        status = TransferStatus()
        onChanged?.invoke()
        Library.io.execute {
            try {
                val address = receiver.start()
                main.post {
                    if (server !== receiver) return@post
                    status = status?.copy(address = address)
                    onChanged?.invoke()
                }
            } catch (e: IOException) {
                failed(e.message ?: "暂时无法开启接收")
            } catch (_: SecurityException) {
                failed("请允许应用访问局域网")
            }
        }
        return START_NOT_STICKY
    }

    private fun failed(reason: String) {
        main.post {
            if (server == null) return@post
            Toast.makeText(this, reason, Toast.LENGTH_SHORT).show()
            stopSelf()
        }
    }

    override fun onDestroy() {
        server?.let { Library.io.execute(it::stop) }
        server = null
        status = null
        onChanged?.invoke()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)!!.createNotificationChannel(
            NotificationChannel(CHANNEL, "局域网传书", NotificationManager.IMPORTANCE_LOW)
        )
        val show = Intent(this, MainActivity::class.java).setAction(SHOW)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val stop = Intent(this, TransferService::class.java).setAction(END)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_wifi)
            .setContentTitle("局域网传书已开启")
            .setContentText("点按查看接收地址和传书进度")
            .setOngoing(true)
            .setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this, 0, show, PendingIntent.FLAG_IMMUTABLE))
            .addAction(Notification.Action.Builder(null, "结束接收",
                PendingIntent.getService(this, 0, stop, PendingIntent.FLAG_IMMUTABLE)).build())
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }
}
