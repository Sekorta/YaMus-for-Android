package ru.yamus.app.core.player

import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Локальный HTTP-сервер, который отдаёт расшифрованный аудиопоток MediaPlayer'у.
 *
 * Яндекс отдаёт файлы в транспорте encraw — AES-128-CTR. Расшифровка на лету
 * позволяет не скачивать трек целиком и поддерживает перемотку: MediaPlayer
 * запрашивает Range, мы открываем upstream с выровненного по 16 байтам смещения
 * и инициализируем счётчик AES с нужного блока.
 *
 * Ответы строятся по RFC 9110: запрос без Range получает 200 OK с полным
 * файлом (некоторые прошивки не принимают 206 без запрошенного диапазона),
 * а 206 Partial Content отдаётся только на корректный Range.
 */
object StreamProxy {

    data class Source(
        val url: String,
        val keyHex: String?,
        val contentType: String = "audio/mpeg",
        /** Кодек из ответа API: mp3, aac, aac-mp4, flac, flac-mp4. */
        val codec: String = ""
    )

    /** Разобранный заголовок Range: один диапазон байтов. */
    private data class RangeRequest(
        /** Начало диапазона; для суффикса `-N` хранится -N. */
        val start: Long,
        /** Конец диапазона включительно или -1, если не указан. */
        val end: Long,
        /** Суффиксная форма `bytes=-N`: последние N байт файла. */
        val suffix: Boolean = false
    )

    private val started = AtomicBoolean(false)

    @Volatile
    private var serverSocket: ServerSocket? = null

    @Volatile
    private var port: Int = 0

    @Volatile
    private var source: Source? = null

    fun start() {
        if (!started.compareAndSet(false, true)) return
        try {
            val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
            serverSocket = socket
            port = socket.localPort
            android.util.Log.i("YaMusProxy", "started on port $port")
            val thread = Thread({ acceptLoop(socket) }, "YaMusStreamProxy")
            thread.isDaemon = true
            thread.start()
        } catch (e: Exception) {
            android.util.Log.e("YaMusProxy", "start failed", e)
            started.set(false)
        }
    }

    fun setSource(value: Source): String {
        start()
        source = value
        return "http://127.0.0.1:$port/stream"
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (!socket.isClosed) {
            try {
                val client = socket.accept()
                val thread = Thread({ handle(client) }, "YaMusStreamClient")
                thread.isDaemon = true
                thread.start()
            } catch (e: Exception) {
                if (socket.isClosed) break
            }
        }
    }

    private fun handle(client: Socket) {
        try {
            // Не используем client.use {}: на Android 4.x java.net.Socket
            // не реализует java.io.Closeable, и Kotlin-овский use падает
            // с ClassCastException ещё до чтения запроса.
            val input = BufferedInputStream(client.getInputStream())
            val reader = BufferedReader(InputStreamReader(input, "ISO-8859-1"))
            val requestLine = reader.readLine() ?: return
            var rangeHeader: String? = null
            var line: String? = reader.readLine()
            while (!line.isNullOrEmpty()) {
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(":", "").trim()
                }
                line = reader.readLine()
            }
            val current = source ?: return
            val headOnly = requestLine.startsWith("HEAD", ignoreCase = true)
            android.util.Log.d("YaMusProxy", "client: $requestLine range=${rangeHeader ?: "-"}")
            serve(client.getOutputStream(), current, rangeHeader, headOnly)
        } catch (e: Exception) {
            android.util.Log.w("YaMusProxy", "client failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Разбирает заголовок Range. Возвращает null, если диапазон отсутствует
     * или задан в неподдерживаемой форме (несколько диапазонов, мусор) —
     * тогда по RFC сервер вправе отдать файл целиком как 200 OK.
     */
    private fun parseRange(header: String?): RangeRequest? {
        if (header.isNullOrBlank()) return null
        val value = header.trim()
        if (!value.startsWith("bytes=", ignoreCase = true)) return null
        // Составные диапазоны (через запятую) не поддерживаем: отдаём весь файл.
        if (value.indexOf(',') >= 0) return null
        val spec = value.substring(5).trim()
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val first = spec.substring(0, dash).trim()
        val second = spec.substring(dash + 1).trim()
        return if (first.isEmpty()) {
            val count = second.toLongOrNull() ?: return null
            if (count <= 0) return null
            RangeRequest(start = -count, end = -1, suffix = true)
        } else {
            val start = first.toLongOrNull() ?: return null
            if (start < 0) return null
            if (second.isEmpty()) {
                RangeRequest(start = start, end = -1)
            } else {
                val end = second.toLongOrNull() ?: return null
                if (end < start) return null
                RangeRequest(start = start, end = end)
            }
        }
    }

    /** Сколько раз подряд пробуем переподключиться к источнику. */
    private const val MAX_CONSECUTIVE_RETRIES = 4

    /** Общий предохранитель от бесконечной серии обрывов на одном ответе. */
    private const val MAX_TOTAL_RECONNECTS = 96

    private fun openUpstream(src: Source, aligned: Long): HttpURLConnection {
        return (URL(src.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 30000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0")
            setRequestProperty("Accept", "*/*")
            if (aligned > 0) setRequestProperty("Range", "bytes=$aligned-")
        }
    }

    private fun upstreamTotal(connection: HttpURLConnection): Long {
        val contentRange = connection.getHeaderField("Content-Range")
        if (contentRange != null) {
            val value = contentRange.substringAfterLast("/", "").toLongOrNull() ?: -1L
            if (value > 0) return value
        }
        val lengthHeader = connection.getHeaderField("Content-Length")
        return lengthHeader?.toLongOrNull() ?: connection.contentLength.toLong()
    }

    private fun openInitial(src: Source, aligned: Long): HttpURLConnection? {
        var attempt = 0
        while (attempt < 3) {
            if (attempt > 0) {
                try {
                    Thread.sleep(250L * attempt)
                } catch (_: InterruptedException) {
                }
            }
            val connection = try {
                openUpstream(src, aligned)
            } catch (e: Exception) {
                android.util.Log.w(
                    "YaMusProxy",
                    "upstream open failed: ${e.javaClass.simpleName}: ${e.message}"
                )
                null
            }
            if (connection != null) {
                val code = try {
                    connection.responseCode
                } catch (_: Exception) {
                    -1
                }
                if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                    return connection
                }
                android.util.Log.w("YaMusProxy", "upstream initial got $code")
                try {
                    connection.disconnect()
                } catch (_: Exception) {
                }
            }
            attempt++
        }
        return null
    }

    private fun serve(
        output: OutputStream,
        src: Source,
        rangeHeader: String?,
        headOnly: Boolean
    ) {
        var connection: HttpURLConnection? = null
        try {
            val requested = parseRange(rangeHeader)
            val preambleStart = when {
                requested == null -> 0L
                requested.suffix -> 0L
                else -> requested.start
            }
            val alignedStart = preambleStart - (preambleStart % 16L)
            connection = openInitial(src, alignedStart)
            if (connection == null) {
                android.util.Log.w("YaMusProxy", "upstream unavailable for ${src.url.take(60)}")
                writeError(output)
                return
            }

            val code = connection.responseCode
            android.util.Log.d("YaMusProxy", "upstream $code for ${src.url.take(60)}")
            val total = upstreamTotal(connection)
            var upstreamStart = if (code == HttpURLConnection.HTTP_PARTIAL) alignedStart else 0L

            // Определяем итоговый диапазон ответа.
            var status = "200 OK"
            var start = 0L
            var end = if (total > 0) total - 1 else -1L
            if (requested != null) {
                if (requested.suffix) {
                    if (total <= 0) {
                        // Без общего размера суффикс вычислить нельзя — отдаём файл целиком.
                        status = "200 OK"
                    } else {
                        start = (total - (-requested.start)).coerceAtLeast(0L)
                        end = total - 1
                        status = "206 Partial Content"
                    }
                } else {
                    if (total > 0 && requested.start >= total) {
                        writeRangeNotSatisfiable(output, total)
                        return
                    }
                    start = requested.start
                    end = when {
                        total > 0 -> if (requested.end >= 0) minOf(requested.end, total - 1) else total - 1
                        requested.end >= 0 -> requested.end
                        else -> -1L
                    }
                    status = "206 Partial Content"
                }
            }
            val length = if (end >= 0) end - start + 1 else -1L

            val headers = StringBuilder()
            headers.append("HTTP/1.1 ").append(status).append("\r\n")
            headers.append("Content-Type: ").append(src.contentType).append("\r\n")
            headers.append("Accept-Ranges: bytes\r\n")
            if (status.startsWith("206")) {
                if (total > 0 && end >= 0) {
                    headers.append("Content-Range: bytes ").append(start).append('-')
                        .append(end).append('/').append(total).append("\r\n")
                } else if (end >= 0) {
                    headers.append("Content-Range: bytes ").append(start).append('-')
                        .append(end).append("/*\r\n")
                }
            }
            if (length > 0) {
                headers.append("Content-Length: ").append(length).append("\r\n")
            }
            headers.append("Connection: close\r\n\r\n")
            output.write(headers.toString().toByteArray(Charsets.ISO_8859_1))
            output.flush()
            if (headOnly) return

            // Позиция в исходном (расшифрованном) файле, которую отдадим следующей.
            var pos = start
            var retries = 0
            var totalReconnects = 0
            // Как и в TrackDownloader: расшифровываем в переиспользуемый буфер,
            // чтобы не плодить мусор и не провоцировать частые GC при проигрывании.
            val buffer = ByteArray(64 * 1024)
            val plain = ByteArray(64 * 1024 + 32)

            while (true) {
                val stream = try {
                    connection!!.inputStream
                } catch (e: Exception) {
                    android.util.Log.w(
                        "YaMusProxy",
                        "upstream input failed: ${e.javaClass.simpleName}: ${e.message}"
                    )
                    null
                }
                if (stream == null) {
                    // Не удалось открыть поток у текущего соединения — пробуем
                    // переподключиться так же, как при обрыве посреди данных.
                    if (retries >= MAX_CONSECUTIVE_RETRIES ||
                        totalReconnects >= MAX_TOTAL_RECONNECTS
                    ) {
                        android.util.Log.w("YaMusProxy", "upstream unavailable at $pos, giving up")
                        return
                    }
                    retries++
                    totalReconnects++
                    try {
                        connection?.disconnect()
                    } catch (_: Exception) {
                    }
                    connection = reconnect(src, pos, retries)
                    if (connection == null) return
                    upstreamStart = adjustUpstreamStart(connection, pos, upstreamStart)
                    continue
                }

                val cipher = src.keyHex?.takeIf { it.isNotBlank() }?.let {
                    createCipher(it, upstreamStart)
                }
                var useOffsetUpdate = cipher != null
                val skip = (pos - upstreamStart).coerceAtLeast(0L)
                var skipped = 0L
                var cleanEof = false
                var clientFailed = false

                while (true) {
                    val read = try {
                        stream.read(buffer)
                    } catch (e: Exception) {
                        android.util.Log.w(
                            "YaMusProxy",
                            "upstream read failed at $pos: ${e.javaClass.simpleName}: ${e.message}"
                        )
                        // Обрыв чтения — не конец файла: ниже попробуем переподключиться.
                        cleanEof = false
                        break
                    }
                    if (read < 0) {
                        // Нормальный конец потока.
                        cleanEof = true
                        break
                    }
                    if (read == 0) continue
                    // Данные пошли — серия неудач прервана, счётчик сбрасываем.
                    retries = 0

                    var data = buffer
                    var offset = 0
                    var count = read
                    if (cipher != null) {
                        if (useOffsetUpdate) {
                            val decrypted = try {
                                cipher.update(buffer, 0, read, plain, 0)
                            } catch (_: Exception) {
                                useOffsetUpdate = false
                                -1
                            }
                            if (useOffsetUpdate) {
                                count = decrypted
                                data = plain
                            }
                        }
                        if (!useOffsetUpdate) {
                            val decrypted = try {
                                cipher.update(buffer, 0, read)
                            } catch (_: Exception) {
                                null
                            } ?: continue
                            data = decrypted
                            count = decrypted.size
                        }
                        if (count <= 0) continue
                    }
                    if (skipped < skip) {
                        val toSkip = minOf(skip - skipped, count.toLong()).toInt()
                        offset += toSkip
                        count -= toSkip
                        skipped += toSkip
                    }
                    if (count > 0) {
                        if (end >= 0 && pos + count > end + 1) {
                            count = (end + 1 - pos).toInt()
                        }
                        if (count > 0) {
                            try {
                                output.write(data, offset, count)
                                output.flush()
                            } catch (e: Exception) {
                                android.util.Log.d(
                                    "YaMusProxy",
                                    "client closed at $pos: ${e.javaClass.simpleName}"
                                )
                                clientFailed = true
                                break
                            }
                            pos += count
                        }
                    }
                    if (end >= 0 && pos > end) break
                }

                if (clientFailed) return
                if (end >= 0 && pos > end) return
                if (end < 0 && cleanEof) return

                // Соединение с Яндексом могло протухнуть, пока MediaPlayer
                // читал из своего кэша. Открываем новое с нужного смещения и
                // досылаем остаток в тот же ответ клиенту.
                if (retries >= MAX_CONSECUTIVE_RETRIES ||
                    totalReconnects >= MAX_TOTAL_RECONNECTS
                ) {
                    android.util.Log.w("YaMusProxy", "upstream lost at $pos, giving up")
                    return
                }
                retries++
                totalReconnects++
                android.util.Log.w("YaMusProxy", "reconnecting upstream at $pos")
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                }
                connection = reconnect(src, pos, retries)
                if (connection == null) return
                upstreamStart = adjustUpstreamStart(connection, pos, upstreamStart)
            }
        } catch (e: Exception) {
            android.util.Log.w("YaMusProxy", "serve failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            try {
                connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Закрывает старое соединение и открывает новое с выровненного по 16
     * байтам смещения. Возвращает null, если сервер не отдал 200/206.
     */
    private fun reconnect(src: Source, pos: Long, attempt: Int): HttpURLConnection? {
        if (attempt > 1) {
            try {
                Thread.sleep(150L * attempt)
            } catch (_: InterruptedException) {
            }
        }
        val aligned = pos - (pos % 16L)
        val connection = try {
            openUpstream(src, aligned)
        } catch (e: Exception) {
            android.util.Log.w(
                "YaMusProxy",
                "reconnect failed: ${e.javaClass.simpleName}: ${e.message}"
            )
            null
        } ?: return null
        val code = try {
            connection.responseCode
        } catch (_: Exception) {
            -1
        }
        if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
            android.util.Log.d("YaMusProxy", "reconnected at $aligned ($code)")
            return connection
        }
        android.util.Log.w("YaMusProxy", "reconnect got $code")
        try {
            connection.disconnect()
        } catch (_: Exception) {
        }
        return null
    }

    private fun adjustUpstreamStart(
        connection: HttpURLConnection,
        pos: Long,
        fallback: Long
    ): Long {
        val code = try {
            connection.responseCode
        } catch (_: Exception) {
            return fallback
        }
        if (code != HttpURLConnection.HTTP_PARTIAL) return 0L
        val contentRange = connection.getHeaderField("Content-Range")
        val rangeStart = contentRange
            ?.substringAfter("bytes ", "")
            ?.substringBefore("-")
            ?.trim()
            ?.toLongOrNull()
        return rangeStart ?: (pos - (pos % 16L))
    }

    internal fun createCipher(keyHex: String, base: Long): Cipher? {
        return try {
            val key = hexToBytes(keyHex)
            if (key.size != 16) return null
            val block = base / 16L
            val iv = ByteArray(16)
            for (i in 0..7) {
                iv[15 - i] = ((block ushr (8 * i)) and 0xFF).toByte()
            }
            val cipher = Cipher.getInstance("AES/CTR/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                IvParameterSpec(iv)
            )
            cipher
        } catch (_: Exception) {
            null
        }
    }

    private fun hexToBytes(value: String): ByteArray {
        val hex = value.trim()
        if (hex.length % 2 != 0) return ByteArray(0)
        val out = ByteArray(hex.length / 2)
        var i = 0
        while (i < hex.length) {
            out[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return out
    }

    private fun writeRangeNotSatisfiable(output: OutputStream, total: Long) {
        try {
            val headers = "HTTP/1.1 416 Range Not Satisfiable\r\n" +
                "Content-Range: bytes */$total\r\n" +
                "Content-Length: 0\r\nConnection: close\r\n\r\n"
            output.write(headers.toByteArray(Charsets.ISO_8859_1))
            output.flush()
        } catch (_: Exception) {
        }
    }

    private fun writeError(output: OutputStream) {
        try {
            val body = "stream error".toByteArray(Charsets.UTF_8)
            val headers = "HTTP/1.1 502 Bad Gateway\r\nContent-Type: text/plain\r\n" +
                "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
            output.write(headers.toByteArray(Charsets.ISO_8859_1))
            output.write(body)
            output.flush()
        } catch (_: Exception) {
        }
    }
}
