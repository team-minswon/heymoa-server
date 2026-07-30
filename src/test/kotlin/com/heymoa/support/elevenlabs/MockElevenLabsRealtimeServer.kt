package com.heymoa.support.elevenlabs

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

class MockElevenLabsRealtimeServer(
    private val acknowledgeSessionStarted: Boolean = true,
    private val sessionStartError: Pair<String, String>? = null,
    private val sessionConfig: Map<String, Any?> = DEFAULT_SESSION_CONFIG,
) : Closeable {
    private val server = MockWebServer()
    private val messages = LinkedBlockingQueue<String>()
    private val scripts = LinkedBlockingQueue<Script>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val opened = LinkedBlockingQueue<WebSocket>()

    @Volatile
    private var latestSocket: WebSocket? = null

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().withWebSocketUpgrade(listener(scripts.poll() ?: Script.Idle))
        }
        server.start()
    }

    fun endpoint(): URI = URI.create(server.url("/v1/speech-to-text/realtime").toString().replaceFirst("http", "ws"))

    fun enqueueTranscript(partials: List<String>, transcript: String) {
        scripts.add(Script.Transcript(partials, transcript))
    }

    fun enqueueFailure(code: String, message: String) {
        scripts.add(Script.Failure(code, message))
    }

    fun enqueueAbnormalClose(code: Int = 1011) {
        scripts.add(Script.AbnormalClose(code))
    }

    fun takeRequest(): RecordedRequest = server.takeRequest(3, TimeUnit.SECONDS)
        ?: error("ElevenLabs WebSocket 요청을 받지 못했습니다.")

    fun takeMessage(): String = messages.poll(3, TimeUnit.SECONDS)
        ?: error("ElevenLabs WebSocket message를 받지 못했습니다.")

    fun receivedMessages(): List<JsonNode> = messages.map(jacksonObjectMapper()::readTree)

    fun sendJson(json: String) {
        checkNotNull(latestSocket) { "ElevenLabs mock WebSocket이 연결되지 않았습니다." }.send(json)
    }

    /**
     * WebSocket 핸드셰이크가 끝나 서버측 소켓이 잡힐 때까지 기다린다. `takeRequest()`는 요청이
     * 도착한 시점에 돌아오므로 그것만 믿고 소켓을 만지면 레이스가 난다.
     */
    fun awaitConnection() {
        opened.poll(3, TimeUnit.SECONDS) ?: error("ElevenLabs mock WebSocket 연결을 받지 못했습니다.")
    }

    fun closeSocket(code: Int, reason: String) {
        checkNotNull(latestSocket) { "ElevenLabs mock WebSocket이 연결되지 않았습니다." }.close(code, reason)
    }

    fun reset() {
        closeConnections()
        messages.clear()
        scripts.clear()
        // opened도 지웁니다. 안 지우면 소비되지 않은 항목이 다음 awaitConnection()을 그냥
        // 통과시켜, 아직 연결되지 않은 소켓을 만지게 됩니다.
        opened.clear()
    }

    override fun close() {
        closeConnections()
        server.close()
    }

    private fun listener(script: Script): WebSocketListener = object : WebSocketListener() {
        private var partialsSent = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            latestSocket = webSocket
            opened += webSocket
            when {
                sessionStartError != null -> webSocket.send(
                    errorJson(sessionStartError.first, sessionStartError.second),
                )

                acknowledgeSessionStarted -> webSocket.send(
                    jacksonObjectMapper().writeValueAsString(
                        mapOf(
                            "message_type" to "session_started",
                            "session_id" to "session-test",
                            "config" to sessionConfig,
                        ),
                    ),
                )
            }
            if (script is Script.AbnormalClose) webSocket.close(script.code, "upstream")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            messages.add(text)
            val message = jacksonObjectMapper().readTree(text)
            if (script is Script.Transcript && message.path("audio_base_64").asText().isNotEmpty() && !partialsSent) {
                partialsSent = true
                script.partials.forEach { partial ->
                    webSocket.send(
                        jacksonObjectMapper().writeValueAsString(
                            mapOf("message_type" to "partial_transcript", "text" to partial),
                        ),
                    )
                }
            }
            if (message.path("commit").asBoolean()) respondToCommit(webSocket, script)
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            error("ElevenLabs mock은 binary client frame을 받지 않습니다.")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
        }
    }

    private fun respondToCommit(webSocket: WebSocket, script: Script) {
        when (script) {
            Script.Idle -> {
                webSocket.send("""{"message_type":"committed_transcript","text":""}""")
                webSocket.send("""{"message_type":"committed_transcript_with_timestamps","text":"","words":[]}""")
            }

            is Script.Transcript -> {
                webSocket.send(
                    jacksonObjectMapper().writeValueAsString(
                        mapOf("message_type" to "committed_transcript", "text" to script.transcript),
                    ),
                )
                webSocket.send(
                    jacksonObjectMapper().writeValueAsString(
                        mapOf(
                            "message_type" to "committed_transcript_with_timestamps",
                            "text" to script.transcript,
                            "language_code" to "ko",
                            "words" to emptyList<Any>(),
                        ),
                    ),
                )
            }

            is Script.Failure -> webSocket.send(errorJson(script.code, script.message))

            is Script.AbnormalClose -> Unit
        }
    }

    private fun errorJson(code: String, message: String): String = jacksonObjectMapper().writeValueAsString(
        mapOf("message_type" to code, "error" to message),
    )

    private fun closeConnections() {
        sockets.forEach { it.close(1000, "test complete") }
        sockets.clear()
        latestSocket = null
    }

    private sealed interface Script {
        data object Idle : Script

        data class Transcript(val partials: List<String>, val transcript: String) : Script

        data class Failure(val code: String, val message: String) : Script

        data class AbnormalClose(val code: Int) : Script
    }

    companion object {
        private val DEFAULT_SESSION_CONFIG = mapOf(
            "sample_rate" to 24_000,
            "audio_format" to "pcm_24000",
            "language_code" to "ko",
            "vad_commit_strategy" to true,
            "model_id" to "scribe_v2_realtime",
            "include_timestamps" to false,
        )
    }
}
