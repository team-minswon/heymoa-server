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

/**
 * Soniox 실시간 STT 를 흉내 낸다 (APP-417).
 *
 * ElevenLabs 목과 결정적으로 다른 점 — **토큰을 밖에서 민다.** 업체가 스스로 내보내는 구조라
 * 「commit 을 받으면 답한다」 같은 반응형 대본이 없다.
 */
class MockSonioxRealtimeServer : Closeable {
    private val server = MockWebServer()

    /** 클라이언트가 보낸 텍스트 메시지 (설정·종료 신호). */
    private val textMessages = LinkedBlockingQueue<String>()

    /** 클라이언트가 보낸 오디오 프레임. **binary 로 오는지 여기서 드러난다.** */
    private val audioFrames = LinkedBlockingQueue<ByteArray>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()

    @Volatile
    private var latestSocket: WebSocket? = null

    /** 대본. 오디오가 오면 partial 을, 빈 frame 이 오면 확정과 종료 표시를 낸다. */
    @Volatile
    private var script: Script? = null

    private data class Script(val partials: List<String>, val transcript: String)

    /**
     * 스트림마다 받은 오디오 바이트. **`start_ms` 를 여기서 만든다** — 진짜 업체가 「받은 오디오의
     * 시간」을 센다는 전제를 흉내 낸다. 상수 0 을 보내면 원점이 틀려도 안 보인다.
     */
    private val receivedBytes = ConcurrentHashMap<WebSocket, AtomicLong>()
    private val connections = AtomicInteger()

    /** 이것이 걸려 있으면 업그레이드 응답을 붙잡는다. 재연결이 connect 에서 머무는 동안을 만든다. */
    @Volatile
    private var handshakeGate: CountDownLatch? = null

    /** 이 소켓의 다음 메시지에서 읽기를 멈춘다. 멈추면 TCP 창이 차서 **보내는 쪽이 매달린다.** */
    @Volatile
    private var hungSocket: WebSocket? = null
    private val hangRelease = RenewableGate()

    /** 켜면 오디오마다 빈 응답을 보낸다. 진짜 업체가 조용한 구간에 무엇을 보내는지는 모른다. */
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

    /** 설정 메시지가 올 때까지 기다렸다가 준다. */
    fun takeConfig(): JsonNode = jacksonObjectMapper().readTree(takeText())

    fun takeText(): String = requireNotNull(textMessages.poll(3, TimeUnit.SECONDS)) {
        "Soniox mock 이 텍스트 메시지를 받지 못했습니다."
    }

    fun takeAudio(): ByteArray = requireNotNull(audioFrames.poll(3, TimeUnit.SECONDS)) {
        "Soniox mock 이 오디오 프레임을 받지 못했습니다."
    }

    /**
     * 대본을 건다. 오디오 첫 프레임에 [partials] 를 비확정으로 내고, **빈 frame** 에
     * [transcript] 를 확정 + `<end>` + `finished` 로 낸다.
     *
     * **업체가 스스로 내보내는 구조**라 「commit 을 받으면 답한다」 같은 반응형 대본이 아니다.
     */
    fun enqueueTranscript(partials: List<String>, transcript: String) {
        script = Script(partials, transcript)
    }

    /** 오디오가 실제로 업체까지 나갔나. 앱 안에서 멈추면 0 이다. */
    fun receivedAudioFrameCount(): Int = audioFrames.size

    /** 업체가 스스로 토큰을 내보낸다. `{"text":..., "is_final":...}` 를 그대로 싣는다. */
    fun emitTokens(vararg tokens: Map<String, Any?>) {
        send("""{"tokens":${jacksonObjectMapper().writeValueAsString(tokens.toList())}}""")
    }

    /** **`tokens` 를 같이 싣는다.** 업체가 그렇게 보내고, 그것이 디코더의 급소였다. */
    fun emitFinished() = send("""{"tokens":[],"final_audio_proc_ms":1560,"total_audio_proc_ms":1680,"finished":true}""")

    /** **`error_type` 을 싣는다.** 업체가 분기하라고 한 값이고, 빼면 재연결 판단이 전부 치명으로 간다. */
    fun emitError(code: Int, message: String, type: String = "") =
        send("""{"error_code":$code,"error_type":"$type","error_message":"$message"}""")

    /** 지금 스트림이 받은 오디오 길이(ms). 스트림마다 0 부터다. */
    fun receivedMs(): Long = receivedBytes[checkNotNull(latestSocket)]?.get()?.let(::bytesToMs) ?: 0

    /** 지금까지 열린 스트림 수. 재연결이 일어났는지 여기서 본다. */
    fun connectionCount(): Int = connections.get()

    /**
     * 확정 토큰 하나를 **이 스트림이 받은 오디오 [fromMs]~끝** 에 걸쳐 낸다. [end] 면 `<end>` 를 붙인다.
     * 원점이 맞는지는 이것을 회의 축으로 옮긴 값이 실제 캡처 위치와 같은지로 본다.
     */
    fun emitFinalOverReceived(text: String, fromMs: Long, end: Boolean) {
        val toMs = receivedMs()
        val tokens = buildList {
            add(mapOf("text" to text, "start_ms" to fromMs, "end_ms" to toMs, "is_final" to true))
            if (end) add(mapOf("text" to "<end>", "start_ms" to toMs, "end_ms" to toMs, "is_final" to true))
        }
        send("""{"tokens":${jacksonObjectMapper().writeValueAsString(tokens)}}""")
    }

    /** 다음 연결의 업그레이드를 [releaseHandshake] 까지 붙잡는다. */
    fun holdHandshake(): CountDownLatch = CountDownLatch(1).also { handshakeGate = it }

    fun releaseHandshake() {
        handshakeGate?.countDown()
        handshakeGate = null
    }

    /** 지금 소켓이 **읽기를 멈춘다.** 응답도 없고 TCP 창도 안 비운다 — 업체가 매달린 모양이다. */
    fun hang() {
        hungSocket = checkNotNull(latestSocket)
    }

    /** 서버는 부착 뒤에 업체에 따로 붙는다. 그 연결을 3초까지 기다린다. */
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
            // **빈 frame 이 종료 신호다.** 예전에는 `{"type":"finalize"}` 에 반응했는데,
            // 그것은 스트림을 안 끝내므로 실제 업체는 여기서 finished 를 주지 않는다 —
            // 목이 그렇게 답해 주는 바람에 종료가 되는 줄 알았다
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

        /** 빈 frame 을 받으면 남은 응답과 `finished` 를 보내고 끝낸다. */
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

        /** OkHttp 의 읽기 스레드를 붙잡는다. 그래야 소켓을 안 비워 보내는 쪽이 진짜로 막힌다. */
        private fun hangIfAsked(webSocket: WebSocket) {
            if (webSocket === hungSocket) hangRelease.await()
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
        }
    }
}

/** 16 kHz · mono · PCM16 — 계약값이다. */
private fun bytesToMs(bytes: Long): Long = bytes * 1_000 / (16_000 * 2)

/** reset 마다 다시 닫히는 문. 한 번 열면 끝나는 [CountDownLatch] 를 갈아 끼운다. */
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
