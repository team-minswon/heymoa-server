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

/**
 * 전사 STOMP 엔드포인트에 붙는 테스트 클라이언트.
 *
 * `TranscriptionStompControllerApiTest`가 이 배관을 private 메서드로 들고 있었는데, 그러면
 * 전사 흐름을 인수 테스트로 옮길 때 **같은 80줄을 한 벌 더 복사**해야 한다. 테스트 인프라 중
 * 가장 예민한 자리가 두 벌이 되면 한쪽만 고쳐지는 것이 시간 문제라 여기로 뺐다.
 *
 * 포트는 [Environment]에서 **호출 시점에** 읽는다. `@Value`로 주입하면 안 된다 —
 * `local.server.port`는 웹 서버가 뜬 뒤에 환경에 들어가는데 빈 생성은 그보다 먼저다.
 */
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

    /**
     * 연결하고 `connect` 액션까지 보낸 소켓을 돌려준다.
     *
     * @param cookie `이름=값` 형태의 인증 쿠키. `null`이면 붙이지 않는다 — handshake 거부를 보는 테스트가 쓴다.
     * @param ticket 연결 티켓(APP-1546). 있으면 주소의 `ticket` 쿼리로 붙인다.
     */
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

    /** 같은 인증 handshake로 Note topic SUBSCRIBE frame을 전송한 소켓을 반환한다. */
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

/** 실제 Note topic frame을 보존하며 조건에 맞는 event를 기다리는 테스트 소켓. */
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

    /** 서버가 소켓을 닫을 때까지 기다린다. 닫혔으면 true. */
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

/** 연결된 STOMP 소켓 하나. [TranscriptionSocketClient.connect]가 만든다. */
class TranscriptionSocket internal constructor(
    private val session: StompSession,
    /** 아직 [await]로 소비하지 않은 event들. "아무것도 안 왔다"를 단언할 때 직접 본다. */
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

    /**
     * 조각 좌표를 자동으로 매겨 보낸다 (APP-415·416). 서버가 둘을 필수로 보므로 테스트도 실어야 한다.
     *
     * 좌표 자체를 검증하는 테스트는 [send] 로 header 를 직접 만든다.
     */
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

    /** 브라우저가 보냈다고 말하는 마지막 번호까지 실어 종료한다. */
    fun sendStop(sessionId: String) {
        val headers = StompHeaders().apply {
            destination = "/app/transcription-sessions/$sessionId/stop"
            contentType = MediaType.APPLICATION_JSON
        }
        // **객체로 넘긴다.** 문자열이나 ByteArray 로 주면 클라이언트 쪽 Jackson 이 그것을 값으로
        // 보고 한 번 더 감싼다 — 서버에는 JSON 문자열이나 base64 가 도착한다.
        session.send(headers, mapOf("type" to "stop", "finalChunkSeq" to nextChunkSeq - 1))
    }

    /** 해당 `type`의 event가 올 때까지 기다린다. 그 앞에 온 다른 type은 버린다. */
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
