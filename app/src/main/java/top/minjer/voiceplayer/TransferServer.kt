package top.minjer.voiceplayer

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import fi.iki.elonen.NanoHTTPD
import fi.iki.elonen.NanoHTTPD.Response.Status
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.OutputStream
import java.net.Inet4Address
import java.security.SecureRandom

class TransferServer(context: Context, private val onImported: (Book) -> Unit) {
    private val app = context.applicationContext
    private val library = Library(app)
    private var receiver: Receiver? = null

    @Synchronized
    fun start(): String {
        receiver?.let { return it.address }
        val server = Receiver(localAddress())
        library.clearIncoming()
        server.start(30_000)
        receiver = server
        return server.address
    }

    @Synchronized
    fun stop() {
        receiver?.stop()
        receiver = null
    }

    // 仅在开启接收时取一次快照。没有外网的 Wi-Fi 也可以传书，此时默认网络可能是蜂窝网络。
    @Suppress("DEPRECATION")
    private fun localAddress(): String {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        for (network in manager.allNetworks) {
            val capabilities = manager.getNetworkCapabilities(network) ?: continue
            if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) continue
            val properties = manager.getLinkProperties(network) ?: continue
            for (link in properties.linkAddresses) {
                val ip = link.address
                if (ip is Inet4Address && !ip.isLoopbackAddress) return ip.hostAddress!!
            }
        }
        throw IOException("请连接与电脑相同的 Wi-Fi 后重试")
    }

    private inner class Receiver(private val ip: String) : NanoHTTPD(ip, 0) {
        private val code = "/" + (100000 + SecureRandom().nextInt(900000))
        private val host get() = "$ip:$listeningPort"
        val address get() = "http://$host$code/"
        private val drafts = mutableMapOf<String, IncomingBook>()
        @Volatile private var stopped = false

        override fun stop() {
            stopped = true
            super.stop()
            synchronized(drafts) {
                for (draft in drafts.values) draft.dir.deleteRecursively()
                drafts.clear()
            }
        }

        override fun serve(session: IHTTPSession): Response {
            val response = try {
                route(session)
            } catch (_: JSONException) {
                errorResponse(Status.BAD_REQUEST, "书籍信息格式有误")
            } catch (e: IllegalArgumentException) {
                errorResponse(Status.BAD_REQUEST, e.message ?: "请检查书籍信息")
            } catch (_: IOException) {
                errorResponse(Status.INTERNAL_ERROR, "接收失败，请检查文件、网络和手机剩余空间")
            }
            return response.apply {
                addHeader("Cache-Control", "no-store")
                addHeader("Referrer-Policy", "same-origin")
                addHeader("X-Frame-Options", "DENY")
                addHeader("X-Content-Type-Options", "nosniff")
                // 拒绝不合规请求时可能仍有未读数据，不能将其解释为下一次请求。
                if (status.requestStatus >= 400) closeConnection(true)
            }
        }

        private fun route(session: IHTTPSession): Response {
            val headers = session.headers
            val origin = headers["origin"]
            if (headers["host"] != host || (origin != null && origin != "http://$host")) {
                return errorResponse(Status.FORBIDDEN, "请从手机显示的地址打开传书页面")
            }
            val path = session.uri
            if (session.method == Method.GET && path == code) {
                return newFixedLengthResponse(Status.TEMPORARY_REDIRECT, MIME_PLAINTEXT, "")
                    .apply { addHeader("Location", "$code/") }
            }
            if (!path.startsWith("$code/")) return errorResponse(Status.NOT_FOUND, "接收地址不正确")
            val relative = path.removePrefix("$code/")
            if (session.method == Method.GET) return asset(relative.ifEmpty { "index.html" })
            if (headers["x-voiceplayer"] != "1") return errorResponse(Status.FORBIDDEN, "请使用传书页面导入")
            // 网页按章节顺序提交，锁住写入和提交，停止时先关闭连接再清理未完成目录。
            return synchronized(drafts) {
                if (stopped) return errorResponse(Status.SERVICE_UNAVAILABLE, "手机已关闭接收")
                upload(session, relative)
            }
        }

        private fun asset(path: String): Response {
            val mime = when (path.substringAfterLast('.')) {
                "html" -> "text/html; charset=utf-8"
                "js" -> "text/javascript; charset=utf-8"
                "css" -> "text/css; charset=utf-8"
                "txt" -> "text/plain; charset=utf-8"
                "webp" -> "image/webp"
                "svg" -> "image/svg+xml"
                else -> null
            }
            if (mime == null || !path.matches(Regex("[a-zA-Z0-9_/-]+\\.[a-z]+"))) {
                return errorResponse(Status.NOT_FOUND, "页面不存在")
            }
            return try {
                newChunkedResponse(Status.OK, mime, app.assets.open("web/$path"))
            } catch (_: FileNotFoundException) {
                errorResponse(Status.NOT_FOUND, "页面不存在")
            }
        }

        private fun upload(session: IHTTPSession, path: String): Response {
            if (session.method == Method.POST && path == "api/books") {
                val bytes = ByteArrayOutputStream()
                session.copyBody(bytes, 4096)
                val title = JSONObject(bytes.toString("UTF-8")).optString("title").trim()
                require(title.length in 1..256) { "书名长度应为 1 至 256 个字符" }
                val draft = library.begin(title)
                drafts[draft.id] = draft
                return json(Status.OK, JSONObject().put("id", draft.id))
            }
            if (!path.startsWith("api/books/")) return errorResponse(Status.NOT_FOUND, "未找到导入操作")
            val endpoint = path.removePrefix("api/books/").split('/')
            val draft = drafts[endpoint.first()] ?: return errorResponse(Status.NOT_FOUND, "未找到本次导入的书")
            if (session.method == Method.DELETE && endpoint.size == 1) {
                if (!draft.dir.deleteRecursively()) throw IOException("无法取消导入")
                drafts.remove(draft.id)
            } else if (session.method == Method.POST && endpoint.size == 2) {
                when (endpoint[1]) {
                    "cover" -> session.receive(draft.artwork, 8 * 1024 * 1024L)
                    "tracks" -> addTrack(session, draft)
                    "finish" -> {
                        val book = library.publish(draft)
                        drafts.remove(draft.id)
                        onImported(book)
                    }
                    else -> return errorResponse(Status.NOT_FOUND, "未找到导入操作")
                }
            } else return errorResponse(Status.METHOD_NOT_ALLOWED, "不支持该导入操作")
            return json(Status.OK, JSONObject())
        }

        private fun addTrack(session: IHTTPSession, draft: IncomingBook) {
            val title = session.parameters["name"]?.firstOrNull().orEmpty().trim()
            val ext = session.parameters["ext"]?.firstOrNull().orEmpty().lowercase()
            require(title.length in 1..256) { "章节名长度应为 1 至 256 个字符" }
            require(ext in audioExtensions) { "不支持该音频格式" }
            // 用户填写的章节名只作显示，文件路径始终由接收端生成。
            val file = File(draft.dir, "${draft.chapters.size}.$ext")
            session.receive(file, draft.dir.usableSpace) {
                draft.chapters.add(Chapter(title, file, durationOf(file)))
            }
        }

        private fun durationOf(file: File): Long {
            val media = MediaMetadataRetriever()
            try {
                try {
                    media.setDataSource(file.absolutePath)
                } catch (e: RuntimeException) {
                    throw IllegalArgumentException("手机无法读取该音频", e)
                }
                require(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes") {
                    "文件中没有可用的音轨"
                }
                val duration = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                require(duration != null && duration > 0) { "无法读取音频时长" }
                return duration
            } finally {
                media.release()
            }
        }

        private inline fun IHTTPSession.receive(file: File, limit: Long, validate: () -> Unit = {}) {
            var complete = false
            try {
                file.outputStream().use { copyBody(it, limit) }
                validate()
                complete = true
            } finally {
                if (!complete) file.delete()
            }
        }

        private fun IHTTPSession.copyBody(output: OutputStream, limit: Long) {
            var remaining = headers["content-length"]?.toLongOrNull() ?: 0
            require(remaining > 0) { "接收到空文件" }
            require(remaining <= limit) { "文件过大或手机剩余空间不足" }
            val chunk = ByteArray(minOf(remaining, 64 * 1024L).toInt())
            while (remaining > 0) {
                val n = inputStream.read(chunk, 0, minOf(remaining, chunk.size.toLong()).toInt())
                if (n < 0) throw EOFException()
                output.write(chunk, 0, n)
                remaining -= n
            }
        }

        private fun json(status: Status, body: JSONObject): Response =
            newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString())

        private fun errorResponse(status: Status, message: String) = json(status, JSONObject().put("error", message))
    }

    private companion object {
        val audioExtensions = setOf("mp3", "m4a", "aac", "mp4", "ogg", "opus", "flac", "wav", "webm", "amr", "mka")
    }
}
