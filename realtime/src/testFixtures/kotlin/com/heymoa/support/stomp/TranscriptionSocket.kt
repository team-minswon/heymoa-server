package com.heymoa.support.stomp

import org.springframework.core.env.Environment
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.messaging.converter.ByteArrayMessageConverter
import org.springframework.messaging.converter.CompositeMessageConverter
import org.springframework.messaging.converter.JacksonJsonMessageConverter
import org.springframework.messaging.simp.stomp.StompFrameHandler
import org.springframework.messaging.simp.stomp.StompHeaders
import org.springframework.messaging.simp.stomp.StompSession
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter
import org.springframework.stereotype.Component
import org.springframework.web.socket.WebSocketHttpHeaders
import org.springframework.web.socket.client.standard.StandardWebSocketClient
import org.springframework.web.socket.messaging.WebSocketStompClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.lang.reflect.Type
import java.time.Duration
import java.util.ArrayDeque
import java.util.UUID
import java.util.concurrent.BlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// 포트는 호출 시점에 Environment 에서 읽습니다. `local.server.port` 는 웹 서버가 뜬 뒤에 들어와 빈 생성보다 늦습니다.
@Component
class TranscriptionSocketClient(mapper: JsonMapper, private val environment: Environment) {
    private val client = WebSocketStompClient(StandardWebSocketClient()).apply {
        messageConverter = CompositeMessageConverter(
            listOf(
                ByteArrayMessageConverter(),
                JacksonJsonMessageConverter(mapper),
            ),
        )
    }

    fun connect(
        sessionId: String,
        cookie: String?,
        origin: String = ALLOWED_ORIGIN,
        clientInstanceId: String? = null,
        ticket: String? = null,
    ): TranscriptionSocket {
        val messages = LinkedBlockingQueue<JsonNode>()
        val ready = CompletableFuture<TranscriptionSocket>()
        val headers = WebSocketHttpHeaders().apply {
            this.origin = origin
            if (cookie != null) add(HttpHeaders.COOKIE, cookie)
        }
        val handler = object : StompSessionHandlerAdapter() {
            override fun afterConnected(session: StompSession, connectedHeaders: StompHeaders) {
                val replyId = UUID.randomUUID().toString()
                val socket = TranscriptionSocket(session, messages, replyId, clientInstanceId)
                session.subscribe(
                    "/user/queue/transcription-sessions/$replyId/events",
                    object : StompFrameHandler {
                        override fun getPayloadType(headers: StompHeaders): Type = JsonNode::class.java

                        override fun handleFrame(headers: StompHeaders, payload: Any?) {
                            messages.add(payload as JsonNode)
                        }
                    },
                )
                socket.send(sessionId, "connect")
                ready.complete(socket)
            }

            override fun handleTransportError(session: StompSession, exception: Throwable) {
                ready.completeExceptionally(exception)
            }
        }
        client.connectAsync(
            "ws://localhost:${environment.getRequiredProperty("local.server.port")}/ws/transcriptions" +
                (ticket?.let { "?ticket=$it" } ?: ""),
            headers,
            StompHeaders(),
            handler,
        ).get(3, TimeUnit.SECONDS)
        return ready.get(3, TimeUnit.SECONDS)
    }

    fun subscribeNoteTopic(noteId: String, cookie: String): NoteTopicSocket {
        val productMessages = LinkedBlockingQueue<JsonNode>()
        val controlMessages = LinkedBlockingQueue<JsonNode>()
        val subscriptionFeedback = LinkedBlockingQueue<JsonNode>()
        val ready = CompletableFuture<NoteTopicSocket>()
        val headers = WebSocketHttpHeaders().apply {
            origin = ALLOWED_ORIGIN
            add(HttpHeaders.COOKIE, cookie)
        }
        val handler = object : StompSessionHandlerAdapter() {
            override fun afterConnected(session: StompSession, connectedHeaders: StompHeaders) {
                session.subscribe(
                    "/user/queue/note-subscriptions",
                    object : StompFrameHandler {
                        override fun getPayloadType(headers: StompHeaders): Type = JsonNode::class.java

                        override fun handleFrame(headers: StompHeaders, payload: Any?) {
                            subscriptionFeedback.add(payload as JsonNode)
                        }
                    },
                )
                val topicHandler = noteTopicFrameHandler(productMessages, controlMessages)
                session.subscribe(
                    "/topic/notes/$noteId",
                    topicHandler,
                )
                ready.complete(
                    NoteTopicSocket(session, productMessages, controlMessages, subscriptionFeedback, topicHandler),
                )
            }

            override fun handleTransportError(session: StompSession, exception: Throwable) {
                ready.completeExceptionally(exception)
            }
        }
        client.connectAsync(
            "ws://localhost:${environment.getRequiredProperty("local.server.port")}/ws/transcriptions",
            headers,
            StompHeaders(),
            handler,
        ).get(3, TimeUnit.SECONDS)
        return ready.get(3, TimeUnit.SECONDS)
    }

    private fun noteTopicFrameHandler(
        productMessages: BlockingQueue<JsonNode>,
        controlMessages: BlockingQueue<JsonNode>,
    ) = object : StompFrameHandler {
        override fun getPayloadType(headers: StompHeaders): Type = JsonNode::class.java

        override fun handleFrame(headers: StompHeaders, payload: Any?) {
            val message = payload as JsonNode
            val target = if (message.path("type").asString() == "test.note-topic.ready") {
                controlMessages
            } else {
                productMessages
            }
            target.add(message)
        }
    }

    companion object {
        const val ALLOWED_ORIGIN = "http://localhost:3000"
    }
}

class NoteTopicSocket internal constructor(
    private val session: StompSession,
    private val productMessages: BlockingQueue<JsonNode>,
    private val controlMessages: BlockingQueue<JsonNode>,
    private val subscriptionFeedback: BlockingQueue<JsonNode>,
    private val topicHandler: StompFrameHandler,
) : AutoCloseable {
    private val backlog = ArrayDeque<JsonNode>()

    fun await(predicate: (JsonNode) -> Boolean, timeout: Duration = Duration.ofSeconds(3)): JsonNode {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            backlog.firstOrNull(predicate)?.let {
                backlog.remove(it)
                return it
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) break
            val message = productMessages.poll(
                minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)),
                TimeUnit.NANOSECONDS,
            )
                ?: continue
            if (predicate(message)) return message
            backlog.addLast(message)
        }
        error("조건에 맞는 Note topic event를 받지 못했습니다.")
    }

    fun poll(timeout: Duration = Duration.ofMillis(300)): JsonNode? =
        backlog.pollFirst() ?: productMessages.poll(timeout.toNanos(), TimeUnit.NANOSECONDS)

    fun pollControl(predicate: (JsonNode) -> Boolean, timeout: Duration): JsonNode? {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            val remaining = deadline - System.nanoTime()
            val message = controlMessages.poll(remaining, TimeUnit.NANOSECONDS) ?: return null
            if (predicate(message)) return message
        }
        return null
    }

    val isConnected: Boolean get() = session.isConnected

    fun awaitClosed(timeout: Duration): Boolean {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            if (!session.isConnected) return true
            Thread.sleep(50)
        }
        return !session.isConnected
    }

    fun subscribeAgain(noteId: String) {
        session.subscribe("/topic/notes/$noteId", topicHandler)
    }

    fun pollSubscriptionFeedback(timeout: Duration): JsonNode? =
        subscriptionFeedback.poll(timeout.toNanos(), TimeUnit.NANOSECONDS)

    override fun close() {
        if (session.isConnected) session.disconnect()
    }
}

class TranscriptionSocket internal constructor(
    private val session: StompSession,
    val messages: BlockingQueue<JsonNode>,
    private val replyId: String,
    private val clientInstanceId: String? = null,
) : AutoCloseable {
    private var nextChunkSeq = 0
    private var nextCaptureSamples = 0L

    fun send(sessionId: String, action: String, payload: ByteArray = byteArrayOf()) {
        val headers = StompHeaders().apply {
            destination = "/app/transcription-sessions/$sessionId/$action"
            if (action == "audio") contentType = MediaType.APPLICATION_OCTET_STREAM
            if (action == "connect") set("reply-id", replyId)
            if (action == "connect" && clientInstanceId != null) set("clientInstanceId", clientInstanceId)
        }
        session.send(headers, payload)
    }

    fun sendAudio(sessionId: String, pcm: ByteArray) {
        val headers = StompHeaders().apply {
            destination = "/app/transcription-sessions/$sessionId/audio"
            contentType = MediaType.APPLICATION_OCTET_STREAM
            set("chunkSeq", nextChunkSeq.toString())
            set("captureSamples", nextCaptureSamples.toString())
        }
        session.send(headers, pcm)
        nextChunkSeq++
        nextCaptureSamples += pcm.size / 2
    }

    fun sendRaw(headers: StompHeaders, payload: Any) {
        session.send(headers, payload)
    }

    fun sendStop(sessionId: String) {
        val headers = StompHeaders().apply {
            destination = "/app/transcription-sessions/$sessionId/stop"
            contentType = MediaType.APPLICATION_JSON
        }
        // 객체로 넘깁니다. 문자열·ByteArray 는 클라이언트 쪽 Jackson 이 한 번 더 감싸 JSON 문자열·base64 로 도착합니다.
        session.send(headers, mapOf("type" to "stop", "finalChunkSeq" to nextChunkSeq - 1))
    }

    fun await(type: String, timeout: Duration = Duration.ofSeconds(3)): JsonNode {
        val deadline = System.nanoTime() + timeout.toNanos()
        while (System.nanoTime() < deadline) {
            val message = messages.poll(100, TimeUnit.MILLISECONDS) ?: continue
            if (message["type"].asString() == type) return message
        }
        error("STOMP $type event를 받지 못했습니다.")
    }

    val isConnected: Boolean get() = session.isConnected

    override fun close() {
        if (session.isConnected) session.disconnect()
    }
}
