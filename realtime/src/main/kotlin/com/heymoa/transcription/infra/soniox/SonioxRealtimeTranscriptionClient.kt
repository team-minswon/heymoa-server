package com.heymoa.transcription.infra.soniox

import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.transcription.application.RealtimeTranscriptionPort
import com.heymoa.transcription.application.dto.RealtimeTranscriptionEvent
import com.heymoa.transcription.application.dto.TranscriptionContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@Component
class SonioxRealtimeTranscriptionClient(
    private val objectMapper: ObjectMapper,
    private val properties: TranscriptionProperties,
) : RealtimeTranscriptionPort {
    private val log = LoggerFactory.getLogger(javaClass)
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(properties.soniox.connectTimeout)
        .build()

    override fun connect(
        sampleRate: Int,
        channelCount: Int,
        meeting: TranscriptionContext,
        onEvent: (RealtimeTranscriptionEvent) -> Unit,
    ): SonioxRealtimeTranscriptionConnection {
        val soniox = properties.soniox
        if (soniox.apiKey.isBlank()) {
            throw SonioxRealtimeTranscriptionException.Connection("Soniox API key 가 설정되지 않았습니다.")
        }

        val codec = SonioxRealtimeMessageCodec(objectMapper)
        val ready = CompletableFuture<Unit>()
        val ledger = AudioLedger()
        val listener = Listener(codec, ready, ledger, onEvent)
        log.debug(
            "Soniox 실시간 연결 시작: endpointHost={}, model={}, sampleRate={}",
            soniox.endpoint.host,
            soniox.model,
            sampleRate,
        )
        val webSocket = try {
            httpClient.newWebSocketBuilder()
                .connectTimeout(soniox.connectTimeout)
                .buildAsync(soniox.endpoint, listener)
                .get(soniox.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            throw SonioxRealtimeTranscriptionException.Connection(
                "Soniox realtime WebSocket 연결에 실패했습니다.",
                exception,
            )
        }

        try {
            webSocket.sendText(
                codec.configure(soniox, sampleRate, channelCount, meeting),
                true,
            ).get(soniox.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            webSocket.abort()
            throw SonioxRealtimeTranscriptionException.Connection("Soniox 세션 설정 전송에 실패했습니다.", exception)
        }

        // 업체가 「열렸다」를 안 보내고 오디오 전에는 응답이 없어, 설정이 나간 것을 준비로 봅니다.
        // 그래서 잘못된 키 같은 오류는 connect 실패가 아니라 런타임 Error 이벤트로 옵니다.
        ready.complete(Unit)
        return SonioxRealtimeTranscriptionConnection(webSocket, soniox.sendTimeout, ledger)
    }

    private class Listener(
        private val codec: SonioxRealtimeMessageCodec,
        private val ready: CompletableFuture<Unit>,
        private val ledger: AudioLedger,
        private val onEvent: (RealtimeTranscriptionEvent) -> Unit,
    ) : WebSocket.Listener {
        private val fragments = StringBuilder()
        private val terminal = AtomicBoolean()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            ledger.alive()
            fragments.append(data)
            if (last) {
                val payload = fragments.toString()
                fragments.setLength(0)
                try {
                    val events = codec.decode(payload)
                    if (events.none { it is RealtimeTranscriptionEvent.Error }) ledger.heard()
                    events.forEach(onEvent)
                } catch (exception: SonioxRealtimeTranscriptionException.Protocol) {
                    protocolFailure(webSocket, exception)
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            protocolFailure(
                webSocket,
                SonioxRealtimeTranscriptionException.Protocol("Soniox 는 binary server frame 을 보내지 않습니다."),
            )
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            if (terminal.compareAndSet(false, true)) {
                onEvent(RealtimeTranscriptionEvent.Closed(statusCode, reason))
            }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            val wasReady = ready.isDone && !ready.isCompletedExceptionally
            if (!wasReady) ready.completeExceptionally(error)
            if (terminal.compareAndSet(false, true)) {
                onEvent(RealtimeTranscriptionEvent.Error(CONNECTION_ERROR_CODE, error.message ?: "연결 오류"))
            }
        }

        private fun protocolFailure(webSocket: WebSocket, exception: SonioxRealtimeTranscriptionException.Protocol) {
            if (terminal.compareAndSet(false, true)) {
                onEvent(
                    RealtimeTranscriptionEvent.Error(
                        PROTOCOL_ERROR_CODE,
                        exception.message ?: "Soniox protocol 오류가 발생했습니다.",
                    ),
                )
                webSocket.abort()
            }
        }
    }

    companion object {
        const val CONNECTION_ERROR_CODE = "CONNECTION_ERROR"
        const val PROTOCOL_ERROR_CODE = "PROTOCOL_ERROR"
    }
}
