package com.heymoa.support.soniox

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.ByteString
import java.io.Closeable
import java.net.URI
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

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

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().withWebSocketUpgrade(listener())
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

    fun emitError(code: Int, message: String) = send("""{"error_code":$code,"error_message":"$message"}""")

    fun send(json: String) {
        checkNotNull(latestSocket) { "Soniox mock WebSocket 이 연결되지 않았습니다." }.send(json)
    }

    fun closeSocket(code: Int, reason: String) {
        checkNotNull(latestSocket) { "Soniox mock WebSocket 이 연결되지 않았습니다." }.close(code, reason)
    }

    fun reset() {
        script = null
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
            latestSocket = webSocket
        }

        private var partialsSent = false

        override fun onMessage(webSocket: WebSocket, text: String) {
            textMessages.add(text)
            // **빈 frame 이 종료 신호다.** 예전에는 `{"type":"finalize"}` 에 반응했는데,
            // 그것은 스트림을 안 끝내므로 실제 업체는 여기서 finished 를 주지 않는다 —
            // 목이 그렇게 답해 주는 바람에 종료가 되는 줄 알았다
            if (text.isEmpty()) finishScript(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            audioFrames.add(bytes.toByteArray())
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

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
        }
    }
}
