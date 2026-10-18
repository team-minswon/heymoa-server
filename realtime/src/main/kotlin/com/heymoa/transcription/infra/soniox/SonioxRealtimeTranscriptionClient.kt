package com.heymoa.transcription.infra.soniox

import com.heymoa.shared.infra.TranscriptionProperties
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
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(properties.soniox.connectTimeout)
        .build()

    /**
     * [sampleRate] 와 [channelCount] 는 그 세션이 실제로 연 값이다. 계약 상수를 여기 박으면
     * 기기가 다른 값을 열었을 때 업체가 다른 속도로 읽는다.
     */
    fun connect(
        sampleRate: Int,
        channelCount: Int,
        meeting: TranscriptionContext = TranscriptionContext.EMPTY,
        onEvent: (SonioxRealtimeTranscriptionEvent) -> Unit,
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

        // 설정이 첫 메시지다. 이것이 나가야 세션이 열린다.
        try {
            webSocket.sendText(
                codec.configure(soniox, sampleRate, channelCount, meeting),
                true,
            ).get(soniox.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            webSocket.abort()
            throw SonioxRealtimeTranscriptionException.Connection("Soniox 세션 설정 전송에 실패했습니다.", exception)
        }

        // 업체가 「열렸다」를 안 보낸다. 오디오가 흐르기 전에는 응답이 없으므로 첫 메시지를
        // 기다리면 connect 가 오디오를 기다리게 된다. 설정이 나간 것을 준비로 본다.
        //
        // 대가는 잘못된 키 같은 오류가 connect 실패가 아니라 런타임 Error 이벤트로 온다는
        // 것이다. 스트림 핸들러의 재연결·실패 경로가 그것을 받는다.
        ready.complete(Unit)
        return SonioxRealtimeTranscriptionConnection(webSocket, soniox.sendTimeout, ledger)
    }

    private class Listener(
        private val codec: SonioxRealtimeMessageCodec,
        private val ready: CompletableFuture<Unit>,
        private val ledger: AudioLedger,
        private val onEvent: (SonioxRealtimeTranscriptionEvent) -> Unit,
    ) : WebSocket.Listener {
        private val fragments = StringBuilder()
        private val terminal = AtomicBoolean()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            // 이벤트가 안 되는 메시지도 센다. 토큰 없는 진행 보고도 「업체가 살아 있다」는 뜻이다
            ledger.alive()
            fragments.append(data)
            if (last) {
                val payload = fragments.toString()
                fragments.setLength(0)
                try {
                    val events = codec.decode(payload)
                    // 오류 메시지는 살아 있다는 답이지 소리를 들었다는 답이 아니다
                    if (events.none { it is SonioxRealtimeTranscriptionEvent.Error }) ledger.heard()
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
                onEvent(SonioxRealtimeTranscriptionEvent.Closed(statusCode, reason))
            }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            val wasReady = ready.isDone && !ready.isCompletedExceptionally
            if (!wasReady) ready.completeExceptionally(error)
            if (terminal.compareAndSet(false, true)) {
                onEvent(SonioxRealtimeTranscriptionEvent.Error(CONNECTION_ERROR_CODE, error.message ?: "연결 오류"))
            }
        }

        private fun protocolFailure(webSocket: WebSocket, exception: SonioxRealtimeTranscriptionException.Protocol) {
            if (terminal.compareAndSet(false, true)) {
                onEvent(
                    SonioxRealtimeTranscriptionEvent.Error(
                        PROTOCOL_ERROR_CODE,
                        exception.message ?: "Soniox protocol 오류가 발생했습니다.",
                    ),
                )
                webSocket.abort()
            }
        }
    }

    companion object {
        /**
         * 업체가 보낸 오류가 아니라 transport 가 죽었을 때 이 client 가 붙이는 코드다.
         * 재연결 대상인지 판단하는 쪽이 이 값으로 구분한다.
         */
        const val CONNECTION_ERROR_CODE = "CONNECTION_ERROR"
        const val PROTOCOL_ERROR_CODE = "PROTOCOL_ERROR"
    }
}
