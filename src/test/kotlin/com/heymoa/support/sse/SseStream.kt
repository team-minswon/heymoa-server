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

/** SSE 프레임 하나. 주석(`: keepalive`)은 [comment] 만 있다. */
data class SseFrame(
    val id: String? = null,
    val event: String? = null,
    val data: String? = null,
    val comment: String? = null,
) {
    val isComment: Boolean get() = id == null && event == null && data == null
}

/**
 * 턴 스트림을 실제 소켓으로 여는 테스트 클라이언트. `ApiTest` 와 인수 테스트가 같이 쓴다.
 *
 * RestAssured 는 본문을 끝까지 읽어야 돌아오므로 **열어 둔 채** 프레임을 하나씩 받거나 중간에 끊는
 * 검사에 못 쓴다. JDK `HttpClient` 로 열고 배경 스레드가 프레임을 큐에 넣는다. [close] 가 곧 브라우저의 끊김이다.
 */
class SseStream private constructor(val status: Int, val errorBody: String?, private val body: InputStream?) :
    AutoCloseable {
    private val queue = LinkedBlockingQueue<Any>()

    @Volatile
    var ended: Boolean = false
        private set

    init {
        body?.let { Thread({ read(it) }, "sse-reader").apply { isDaemon = true }.start() }
    }

    /** 다음 프레임. [timeout] 안에 아무것도 안 오거나 스트림이 끝났으면 null — 끝났는지는 [ended] 로 가른다. */
    fun next(timeout: Duration = DEFAULT_TIMEOUT): SseFrame? {
        if (ended) return null
        val item = queue.poll(timeout.toMillis(), TimeUnit.MILLISECONDS) ?: return null
        if (item === END) {
            ended = true
            return null
        }
        return item as SseFrame
    }

    /** 주석을 건너뛴 다음 이벤트. */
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

    /** 서버가 스트림을 닫을 때까지 기다린다. 남은 프레임은 버린다. */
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
            // 서버가 닫았거나 우리가 끊었다. 둘 다 끝이다.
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
                // 브라우저 클라이언트와 같다 — 스트림 실패는 JSON 오류로 내려오므로 둘 다 받는다.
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
