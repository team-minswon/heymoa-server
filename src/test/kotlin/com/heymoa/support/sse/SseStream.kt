package com.heymoa.support.sse

import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.time.Instant
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

data class SseFrame(
    val id: String? = null,
    val event: String? = null,
    val data: String? = null,
    val comment: String? = null,
) {
    val isComment: Boolean get() = id == null && event == null && data == null
}

class SseStream private constructor(val status: Int, val errorBody: String?, private val body: InputStream?) :
    AutoCloseable {
    private val queue = LinkedBlockingQueue<Any>()

    @Volatile
    var ended: Boolean = false
        private set

    init {
        body?.let { Thread({ read(it) }, "sse-reader").apply { isDaemon = true }.start() }
    }

    fun next(timeout: Duration = DEFAULT_TIMEOUT): SseFrame? {
        if (ended) return null
        val item = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS) ?: return null
        if (item === END) {
            ended = true
            return null
        }
        return item as SseFrame
    }

    fun nextEvent(timeout: Duration = DEFAULT_TIMEOUT): SseFrame? {
        val deadline = Instant.now().plus(timeout)
        while (true) {
            val remaining = Duration.between(Instant.now(), deadline)
            if (remaining.isNegative) return null
            val frame = next(remaining) ?: return null
            if (!frame.isComment) return frame
        }
    }

    fun events(count: Int, timeout: Duration = DEFAULT_TIMEOUT): List<SseFrame> =
        (1..count).mapNotNull { nextEvent(timeout) }

    fun awaitEnd(timeout: Duration = DEFAULT_TIMEOUT): Boolean {
        val deadline = Instant.now().plus(timeout)
        while (!ended) {
            val remaining = Duration.between(Instant.now(), deadline)
            if (remaining.isNegative) return false
            if (next(remaining) == null && !ended) return false
        }
        return true
    }

    override fun close() {
        body?.close()
    }

    private fun read(input: InputStream) {
        var id: String? = null
        var event: String? = null
        var data: StringBuilder? = null
        var comment: String? = null
        try {
            input.bufferedReader().use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            if (id != null || event != null || data != null || comment != null) {
                                queue.put(SseFrame(id, event, data?.toString(), comment))
                            }
                            id = null
                            event = null
                            data = null
                            comment = null
                        }

                        line.startsWith(":") -> comment = line.substring(1).trim()

                        else -> {
                            val value = line.substringAfter(':').removePrefix(" ")
                            when (line.substringBefore(':')) {
                                "id" -> id = value

                                "event" -> event = value

                                "data" -> data = (data ?: StringBuilder()).apply {
                                    if (isNotEmpty()) append('\n')
                                    append(value)
                                }
                            }
                        }
                    }
                }
            }
        } catch (_: IOException) {
        } finally {
            queue.put(END)
        }
    }

    companion object {
        private val END = Any()
        private val DEFAULT_TIMEOUT: Duration = Duration.ofSeconds(5)
        private val client: HttpClient = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build()

        fun open(
            port: Int,
            path: String,
            cookie: String,
            after: String? = null,
            lastEventId: String? = null,
        ): SseStream {
            val query = after?.let { "?after=$it" }.orEmpty()
            val request = HttpRequest.newBuilder(URI.create("http://localhost:$port$path$query"))
                .GET()
                .header("Accept", "text/event-stream, application/json")
                .header("Cookie", cookie)
                .apply { lastEventId?.let { header("Last-Event-ID", it) } }
                .build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofInputStream())
            return if (response.statusCode() == 200) {
                SseStream(200, null, response.body())
            } else {
                SseStream(response.statusCode(), response.body().use { it.readAllBytes().decodeToString() }, null)
            }
        }
    }
}
