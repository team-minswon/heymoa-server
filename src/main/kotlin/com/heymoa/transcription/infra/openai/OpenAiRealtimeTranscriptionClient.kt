package com.heymoa.transcription.infra.openai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

@Component
class OpenAiRealtimeTranscriptionClient(
    private val objectMapper: ObjectMapper,
    private val properties: TranscriptionProperties,
) {
    fun connect(onEvent: (OpenAiRealtimeTranscriptionEvent) -> Unit): OpenAiRealtimeTranscriptionConnection {
        val openai = properties.openai
        if (openai.apiKey.isBlank()) {
            throw OpenAiRealtimeTranscriptionException.Connection("OpenAI API key가 설정되지 않았습니다.")
        }
        val endpoint = transcriptionEndpoint(openai.endpoint)
        logger.info(
            "OpenAI realtime WebSocket 연결 시작: endpoint={}, delay={}, connectTimeoutMs={}",
            endpoint,
            openai.delay,
            openai.connectTimeout.toMillis(),
        )
        val codec = OpenAiRealtimeMessageCodec(objectMapper)
        val ready = CompletableFuture<Unit>()
        val listener = Listener(codec, openai.delay, ready, onEvent)
        val client = HttpClient.newBuilder()
            .connectTimeout(openai.connectTimeout)
            .build()
        val webSocket = try {
            client.newWebSocketBuilder()
                .header("Authorization", "Bearer ${openai.apiKey}")
                .connectTimeout(openai.connectTimeout)
                .buildAsync(endpoint, listener)
                .get(openai.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            logger.warn("OpenAI realtime WebSocket handshake 실패: endpoint={}", endpoint, exception)
            throw OpenAiRealtimeTranscriptionException.Connection(
                "OpenAI realtime WebSocket 연결에 실패했습니다.",
                exception,
            )
        }

        try {
            ready.get(openai.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: TimeoutException) {
            webSocket.abort()
            throw OpenAiRealtimeTranscriptionException.Connection(
                "OpenAI session.updated를 제한 시간 안에 받지 못했습니다.",
                exception,
            )
        } catch (exception: Exception) {
            webSocket.abort()
            val cause = exception.cause ?: exception
            logger.warn("OpenAI realtime session 준비 실패: endpoint={}", endpoint, cause)
            throw OpenAiRealtimeTranscriptionException.Connection(
                "OpenAI realtime session 준비에 실패했습니다: ${cause.message}",
                cause,
            )
        }
        logger.info("OpenAI realtime session 준비 완료: endpoint={}", endpoint)
        return OpenAiRealtimeTranscriptionConnection(webSocket, codec)
    }

    private fun transcriptionEndpoint(endpoint: java.net.URI): java.net.URI {
        val hasIntent = endpoint.rawQuery
            ?.split('&')
            ?.any { parameter -> parameter == "intent=transcription" }
            ?: false
        if (hasIntent) return endpoint
        val separator = if (endpoint.rawQuery.isNullOrEmpty()) "?" else "&"
        return java.net.URI.create("$endpoint${separator}intent=transcription")
    }

    private class Listener(
        private val codec: OpenAiRealtimeMessageCodec,
        private val delay: OpenAiTranscriptionDelay,
        private val ready: CompletableFuture<Unit>,
        private val onEvent: (OpenAiRealtimeTranscriptionEvent) -> Unit,
    ) : WebSocket.Listener {
        private val fragments = StringBuilder()
        private val terminal = AtomicBoolean()

        override fun onOpen(webSocket: WebSocket) {
            logger.debug("OpenAI realtime WebSocket handshake 완료")
            webSocket.request(1)
            webSocket.sendText(codec.sessionUpdate(delay), true)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            fragments.append(data)
            if (last) {
                val payload = fragments.toString()
                fragments.setLength(0)
                try {
                    codec.decode(payload)?.let { event ->
                        when (event) {
                            is OpenAiRealtimeTranscriptionEvent.Error -> {
                                logger.warn(
                                    "OpenAI realtime error 수신: eventId={}, code={}, message={}",
                                    event.eventId,
                                    event.code,
                                    event.message,
                                )
                                ready.completeExceptionally(
                                    OpenAiRealtimeTranscriptionException.Connection(
                                        "OpenAI error: code=${event.code}, message=${event.message}",
                                    ),
                                )
                            }

                            is OpenAiRealtimeTranscriptionEvent.Failed -> logger.warn(
                                "OpenAI transcription failed 수신: itemId={}, eventId={}, code={}, message={}",
                                event.itemId,
                                event.eventId,
                                event.code,
                                event.message,
                            )

                            else -> Unit
                        }
                        onEvent(event)
                        if (event == OpenAiRealtimeTranscriptionEvent.SessionUpdated) {
                            ready.complete(Unit)
                        }
                    }
                } catch (exception: OpenAiRealtimeTranscriptionException.Protocol) {
                    protocolFailure(webSocket, exception)
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            protocolFailure(
                webSocket,
                OpenAiRealtimeTranscriptionException.Protocol("OpenAI protocol은 binary server frame을 지원하지 않습니다."),
            )
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            logger.warn("OpenAI realtime WebSocket 종료: statusCode={}, reason={}", statusCode, reason)
            ready.completeExceptionally(
                OpenAiRealtimeTranscriptionException.Connection("OpenAI session 준비 전에 연결이 종료되었습니다."),
            )
            if (terminal.compareAndSet(false, true)) {
                onEvent(OpenAiRealtimeTranscriptionEvent.Closed(statusCode, reason))
            }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            logger.warn("OpenAI realtime WebSocket transport 오류", error)
            ready.completeExceptionally(error)
            if (terminal.compareAndSet(false, true)) {
                onEvent(
                    OpenAiRealtimeTranscriptionEvent.Error(
                        eventId = null,
                        code = "CONNECTION_ERROR",
                        message = "OpenAI realtime WebSocket 연결 오류가 발생했습니다.",
                    ),
                )
            }
        }

        private fun protocolFailure(webSocket: WebSocket, exception: OpenAiRealtimeTranscriptionException.Protocol) {
            ready.completeExceptionally(exception)
            if (terminal.compareAndSet(false, true)) {
                onEvent(
                    OpenAiRealtimeTranscriptionEvent.Error(
                        eventId = null,
                        code = "PROTOCOL_ERROR",
                        message = exception.message ?: "OpenAI protocol 오류가 발생했습니다.",
                    ),
                )
                webSocket.abort()
            }
        }
    }

    companion object {
        private val logger = LoggerFactory.getLogger(OpenAiRealtimeTranscriptionClient::class.java)
    }
}
