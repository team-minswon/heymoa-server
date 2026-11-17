package com.heymoa.support.soniox

import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.io.Closeable
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class MockSonioxRealtimeServer : Closeable {
    private val server = MockWebServer()

    private val textMessages = LinkedBlockingQueue<String>()

    private val audioFrames = LinkedBlockingQueue<ByteArray>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()

    @Volatile
    private var latestSocket: WebSocket? = null

    @Volatile
    private var script: Script? = null

    private data class Script(val partials: List<String>, val transcript: String)

    private val receivedBytes = ConcurrentHashMap<WebSocket, AtomicLong>()
    private val connections = AtomicInteger()

    @Volatile
    private var handshakeGate: CountDownLatch? = null

    @Volatile
    private var hungSocket: WebSocket? = null
    private val hangRelease = RenewableGate()

    @Volatile
    var respondToAudio = false

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                handshakeGate?.await(30, TimeUnit.SECONDS)
                return MockResponse().withWebSocketUpgrade(listener())
            }
        }
        server.start()
    }

    fun endpoint(): URI = URI.create(server.url("/transcribe-websocket").toString().replaceFirst("http", "ws"))

    fun takeConfig(): JsonNode = jacksonObjectMapper().readTree(takeText())

    fun takeText(): String = requireNotNull(textMessages.poll(3, TimeUnit.SECONDS)) {
        "Soniox mock 이 텍스트 메시지를 받지 못했습니다."
    }

    fun takeAudio(): ByteArray = requireNotNull(audioFrames.poll(3, TimeUnit.SECONDS)) {
        "Soniox mock 이 오디오 프레임을 받지 못했습니다."
    }

    fun enqueueTranscript(partials: List<String>, transcript: String) {
        script = Script(partials, transcript)
    }

    fun receivedAudioFrameCount(): Int = audioFrames.size

    fun emitTokens(vararg tokens: Map<String, Any?>) {
        send("""{"tokens":${jacksonObjectMapper().writeValueAsString(tokens.toList())}}""")
    }

    fun emitFinished() = send("""{"tokens":[],"final_audio_proc_ms":1560,"total_audio_proc_ms":1680,"finished":true}""")

    fun emitError(code: Int, message: String, type: String = "") =
        send("""{"error_code":$code,"error_type":"$type","error_message":"$message"}""")

    fun receivedMs(): Long = receivedBytes[checkNotNull(latestSocket)]?.get()?.let(::bytesToMs) ?: 0

    fun connectionCount(): Int = connections.get()

    fun emitFinalOverReceived(text: String, fromMs: Long, end: Boolean) {
        val toMs = receivedMs()
        val tokens = buildList {
            add(mapOf("text" to text, "start_ms" to fromMs, "end_ms" to toMs, "is_final" to true))
            if (end) add(mapOf("text" to "<end>", "start_ms" to toMs, "end_ms" to toMs, "is_final" to true))
        }
        send("""{"tokens":${jacksonObjectMapper().writeValueAsString(tokens)}}""")
    }

    fun holdHandshake(): CountDownLatch = CountDownLatch(1).also { handshakeGate = it }

    fun releaseHandshake() {
        handshakeGate?.countDown()
        handshakeGate = null
    }

    fun hang() {
        hungSocket = checkNotNull(latestSocket)
    }

    fun send(json: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        while (latestSocket == null && System.nanoTime() < deadline) Thread.sleep(20)
        checkNotNull(latestSocket) { "Soniox mock WebSocket 이 연결되지 않았습니다." }.send(json)
    }

    fun closeSocket(code: Int, reason: String) {
        checkNotNull(latestSocket) { "Soniox mock WebSocket 이 연결되지 않았습니다." }.close(code, reason)
    }

    fun reset() {
        script = null
        respondToAudio = false
        releaseHandshake()
        hungSocket = null
        hangRelease.release()
        receivedBytes.clear()
        connections.set(0)
        textMessages.clear()
        audioFrames.clear()
        sockets.forEach { runCatching { it.close(1000, "reset") } }
        sockets.clear()
        latestSocket = null
    }

    override fun close() {
        reset()
        server.shutdown()
    }

    private fun listener(): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            receivedBytes[webSocket] = AtomicLong()
            latestSocket = webSocket
            connections.incrementAndGet()
        }

        private var partialsSent = false

        override fun onMessage(webSocket: WebSocket, text: String) {
            hangIfAsked(webSocket)
            textMessages.add(text)
            // 실제 업체는 빈 frame 에만 finished 를 줍니다. `{"type":"finalize"}` 로는 스트림이 안 끝납니다
            if (text.isEmpty()) finishScript(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            hangIfAsked(webSocket)
            audioFrames.add(bytes.toByteArray())
            val total = receivedBytes.getOrPut(webSocket) { AtomicLong() }.addAndGet(bytes.size.toLong())
            if (respondToAudio) webSocket.send("""{"tokens":[],"total_audio_proc_ms":${bytesToMs(total)}}""")
            val current = script ?: return
            if (partialsSent) return
            partialsSent = true
            current.partials.forEach { partial ->
                webSocket.send(tokensJson(listOf(token(partial, isFinal = false))))
            }
        }

        private fun finishScript(webSocket: WebSocket) {
            val current = script
            if (current != null && current.transcript.isNotEmpty()) {
                webSocket.send(
                    tokensJson(
                        listOf(
                            token(current.transcript, isFinal = true),
                            token("<end>", isFinal = true),
                        ),
                    ),
                )
            }
            webSocket.send(
                """{"tokens":[],"final_audio_proc_ms":1560,"total_audio_proc_ms":1680,"finished":true}""",
            )
        }

        private fun token(text: String, isFinal: Boolean) =
            mapOf("text" to text, "start_ms" to 0, "end_ms" to 0, "is_final" to isFinal)

        private fun tokensJson(tokens: List<Map<String, Any?>>) =
            """{"tokens":${jacksonObjectMapper().writeValueAsString(tokens)}}"""

        private fun hangIfAsked(webSocket: WebSocket) {
            if (webSocket === hungSocket) hangRelease.await()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
        }
    }
}

private fun bytesToMs(bytes: Long): Long = bytes * 1_000 / (16_000 * 2)

private class RenewableGate {
    @Volatile
    private var latch = CountDownLatch(1)

    fun await() {
        latch.await(60, TimeUnit.SECONDS)
    }

    fun release() {
        val old = latch
        latch = CountDownLatch(1)
        old.countDown()
    }
}
