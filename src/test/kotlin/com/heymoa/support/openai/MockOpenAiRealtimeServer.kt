package com.heymoa.support.openai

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

class MockOpenAiRealtimeServer(
    private val acknowledgeSessionUpdate: Boolean = true,
    private val sessionUpdateError: Pair<String, String>? = null,
) : Closeable {
    private val server = MockWebServer()
    private val messages = LinkedBlockingQueue<String>()
    private val scripts = LinkedBlockingQueue<Script>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()

    @Volatile
    private var latestSocket: WebSocket? = null

    fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                MockResponse().withWebSocketUpgrade(listener(scripts.poll() ?: Script.Idle))
        }
        server.start()
    }

    fun endpoint(): URI = URI.create(server.url("/v1/realtime").toString().replaceFirst("http", "ws"))

    fun enqueueTranscript(itemId: String, deltas: List<String>, transcript: String) {
        scripts.add(Script.Transcript(itemId, deltas, transcript))
    }

    fun enqueueFailure(itemId: String, code: String, message: String) {
        scripts.add(Script.Failure(itemId, code, message))
    }

    fun enqueueAbnormalClose(code: Int = 1011) {
        scripts.add(Script.AbnormalClose(code))
    }

    fun takeRequest(): RecordedRequest = server.takeRequest(3, TimeUnit.SECONDS)
        ?: error("OpenAI WebSocket 요청을 받지 못했습니다.")

    fun takeMessage(): String = messages.poll(3, TimeUnit.SECONDS)
        ?: error("OpenAI WebSocket message를 받지 못했습니다.")

    fun receivedMessages(): List<JsonNode> = messages.map(jacksonObjectMapper()::readTree)

    fun sendJson(json: String) {
        checkNotNull(latestSocket) { "OpenAI mock WebSocket이 연결되지 않았습니다." }.send(json)
    }

    fun closeSocket(code: Int, reason: String) {
        checkNotNull(latestSocket) { "OpenAI mock WebSocket이 연결되지 않았습니다." }.close(code, reason)
    }

    fun reset() {
        closeConnections()
        messages.clear()
        scripts.clear()
    }

    override fun close() {
        closeConnections()
        server.close()
    }

    private fun listener(script: Script): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            latestSocket = webSocket
            webSocket.send("""{"type":"session.created"}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            messages.add(text)
            when {
                text.contains("\"type\":\"session.update\"") -> {
                    if (acknowledgeSessionUpdate) {
                        webSocket.send("""{"type":"session.updated"}""")
                    } else if (sessionUpdateError != null) {
                        webSocket.send(
                            jacksonObjectMapper().writeValueAsString(
                                mapOf(
                                    "type" to "error",
                                    "event_id" to "event-session-update",
                                    "error" to mapOf(
                                        "code" to sessionUpdateError.first,
                                        "message" to sessionUpdateError.second,
                                    ),
                                ),
                            ),
                        )
                    }
                    if (script is Script.AbnormalClose) webSocket.close(script.code, "upstream")
                }

                text.contains("\"type\":\"input_audio_buffer.commit\"") -> respondToCommit(webSocket, script)
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            error("OpenAI mock은 binary client frame을 받지 않습니다.")
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            sockets -= webSocket
        }
    }

    private fun respondToCommit(webSocket: WebSocket, script: Script) {
        when (script) {
            Script.Idle -> Unit

            is Script.Transcript -> {
                webSocket.send("""{"type":"input_audio_buffer.committed","item_id":"${script.itemId}"}""")
                script.deltas.forEach { delta ->
                    webSocket.send(
                        jacksonObjectMapper().writeValueAsString(
                            mapOf(
                                "type" to "conversation.item.input_audio_transcription.delta",
                                "item_id" to script.itemId,
                                "delta" to delta,
                            ),
                        ),
                    )
                }
                webSocket.send(
                    jacksonObjectMapper().writeValueAsString(
                        mapOf(
                            "type" to "conversation.item.input_audio_transcription.completed",
                            "item_id" to script.itemId,
                            "transcript" to script.transcript,
                        ),
                    ),
                )
            }

            is Script.Failure -> {
                webSocket.send("""{"type":"input_audio_buffer.committed","item_id":"${script.itemId}"}""")
                webSocket.send(
                    jacksonObjectMapper().writeValueAsString(
                        mapOf(
                            "type" to "conversation.item.input_audio_transcription.failed",
                            "item_id" to script.itemId,
                            "event_id" to "event-${script.itemId}",
                            "error" to mapOf("code" to script.code, "message" to script.message),
                        ),
                    ),
                )
            }

            is Script.AbnormalClose -> Unit
        }
    }

    private fun closeConnections() {
        sockets.forEach { it.close(1000, "test complete") }
        sockets.clear()
        latestSocket = null
    }

    private sealed interface Script {
        data object Idle : Script

        data class Transcript(val itemId: String, val deltas: List<String>, val transcript: String) : Script

        data class Failure(val itemId: String, val code: String, val message: String) : Script

        data class AbnormalClose(val code: Int) : Script
    }
}
