package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.transcription.infra.TranscriptionProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.nio.ByteBuffer
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

@Component
class ElevenLabsRealtimeTranscriptionClient(
    private val objectMapper: ObjectMapper,
    private val properties: TranscriptionProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val httpClient = HttpClient.newBuilder()
        .connectTimeout(properties.elevenlabs.connectTimeout)
        .build()

    fun connect(onEvent: (ElevenLabsRealtimeTranscriptionEvent) -> Unit): ElevenLabsRealtimeTranscriptionConnection {
        val elevenlabs = properties.elevenlabs
        if (elevenlabs.apiKey.isBlank()) {
            throw ElevenLabsRealtimeTranscriptionException.Connection("ElevenLabs API key가 설정되지 않았습니다.")
        }
        require(elevenlabs.vadSilenceThreshold.toMillis() in 300..3_000) {
            "ElevenLabs VAD silence threshold는 0.3초에서 3초 사이여야 합니다."
        }
        require(elevenlabs.vadThreshold in 0.1..0.9) {
            "ElevenLabs VAD threshold는 0.1에서 0.9 사이여야 합니다."
        }

        val endpoint = transcriptionEndpoint(elevenlabs)
        val codec = ElevenLabsRealtimeMessageCodec(objectMapper)
        val ready = CompletableFuture<Unit>()
        val listener = Listener(codec, ready, onEvent)
        log.debug(
            "ElevenLabs realtime WebSocket 연결 시작: endpointHost={}, endpointPath={}, connectTimeoutMs={}",
            endpoint.host,
            endpoint.path,
            elevenlabs.connectTimeout.toMillis(),
        )
        val webSocket = try {
            httpClient.newWebSocketBuilder()
                .header("xi-api-key", elevenlabs.apiKey)
                .connectTimeout(elevenlabs.connectTimeout)
                .buildAsync(endpoint, listener)
                .get(elevenlabs.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: Exception) {
            throw ElevenLabsRealtimeTranscriptionException.Connection(
                "ElevenLabs realtime WebSocket 연결에 실패했습니다.",
                exception,
            )
        }

        try {
            ready.get(elevenlabs.connectTimeout.toMillis(), TimeUnit.MILLISECONDS)
        } catch (exception: TimeoutException) {
            webSocket.abort()
            throw ElevenLabsRealtimeTranscriptionException.Connection(
                "ElevenLabs session_started를 제한 시간 안에 받지 못했습니다.",
                exception,
            )
        } catch (exception: Exception) {
            webSocket.abort()
            val cause = exception.cause ?: exception
            throw ElevenLabsRealtimeTranscriptionException.Connection(
                "ElevenLabs realtime session 준비에 실패했습니다: ${cause.message}",
                cause,
            )
        }
        log.debug(
            "ElevenLabs realtime session 준비 완료: endpointHost={}, endpointPath={}",
            endpoint.host,
            endpoint.path,
        )
        return ElevenLabsRealtimeTranscriptionConnection(webSocket, codec)
    }

    private fun transcriptionEndpoint(properties: TranscriptionProperties.ElevenLabsProperties): URI {
        val separator = if (properties.endpoint.rawQuery.isNullOrEmpty()) "?" else "&"
        val query = listOf(
            "model_id=scribe_v2_realtime",
            "audio_format=$AUDIO_FORMAT",
            "language_code=ko",
            "commit_strategy=vad",
            "include_timestamps=false",
            "vad_silence_threshold_secs=${properties.vadSilenceThreshold.toMillis() / 1_000.0}",
            "vad_threshold=${properties.vadThreshold}",
            "min_speech_duration_ms=100",
            "min_silence_duration_ms=100",
            "no_verbatim=false",
        ).joinToString("&")
        return URI.create("${properties.endpoint}$separator$query")
    }

    private class Listener(
        private val codec: ElevenLabsRealtimeMessageCodec,
        private val ready: CompletableFuture<Unit>,
        private val onEvent: (ElevenLabsRealtimeTranscriptionEvent) -> Unit,
    ) : WebSocket.Listener {
        private val fragments = StringBuilder()
        private val terminal = AtomicBoolean()

        override fun onOpen(webSocket: WebSocket) {
            webSocket.request(1)
        }

        override fun onText(webSocket: WebSocket, data: CharSequence, last: Boolean): CompletionStage<*>? {
            fragments.append(data)
            if (last) {
                val payload = fragments.toString()
                fragments.setLength(0)
                try {
                    codec.decode(payload)?.let { event ->
                        if (
                            event is ElevenLabsRealtimeTranscriptionEvent.Error &&
                            ready.completeExceptionally(
                                ElevenLabsRealtimeTranscriptionException.Connection(
                                    "ElevenLabs error: code=${event.code}, message=${event.message}",
                                ),
                            )
                        ) {
                            return@let
                        }
                        if (event is ElevenLabsRealtimeTranscriptionEvent.SessionStarted) {
                            validateSessionConfig(event.config)
                            ready.complete(Unit)
                        }
                        onEvent(event)
                    }
                } catch (exception: ElevenLabsRealtimeTranscriptionException.Protocol) {
                    protocolFailure(webSocket, exception)
                }
            }
            webSocket.request(1)
            return null
        }

        override fun onBinary(webSocket: WebSocket, data: ByteBuffer, last: Boolean): CompletionStage<*>? {
            protocolFailure(
                webSocket,
                ElevenLabsRealtimeTranscriptionException.Protocol(
                    "ElevenLabs protocol은 binary server frame을 지원하지 않습니다.",
                ),
            )
            return null
        }

        override fun onClose(webSocket: WebSocket, statusCode: Int, reason: String): CompletionStage<*>? {
            val wasReady = ready.isDone && !ready.isCompletedExceptionally
            if (!wasReady) {
                ready.completeExceptionally(
                    ElevenLabsRealtimeTranscriptionException.Connection(
                        "ElevenLabs session 준비 전에 연결이 종료되었습니다.",
                    ),
                )
            }
            if (wasReady && terminal.compareAndSet(false, true)) {
                onEvent(ElevenLabsRealtimeTranscriptionEvent.Closed(statusCode, reason))
            }
            return null
        }

        override fun onError(webSocket: WebSocket, error: Throwable) {
            val wasReady = ready.isDone && !ready.isCompletedExceptionally
            if (!wasReady) ready.completeExceptionally(error)
            if (wasReady && terminal.compareAndSet(false, true)) {
                onEvent(ElevenLabsRealtimeTranscriptionEvent.Error(CONNECTION_ERROR_CODE, error.message ?: "연결 오류"))
            }
        }

        private fun protocolFailure(
            webSocket: WebSocket,
            exception: ElevenLabsRealtimeTranscriptionException.Protocol,
        ) {
            val wasReady = ready.isDone && !ready.isCompletedExceptionally
            if (!wasReady) ready.completeExceptionally(exception)
            if (wasReady && terminal.compareAndSet(false, true)) {
                onEvent(
                    ElevenLabsRealtimeTranscriptionEvent.Error(
                        "PROTOCOL_ERROR",
                        exception.message ?: "ElevenLabs protocol 오류가 발생했습니다.",
                    ),
                )
                webSocket.abort()
            }
        }

        private fun validateSessionConfig(config: ElevenLabsRealtimeTranscriptionEvent.SessionConfig) {
            val mismatches = buildList {
                if (config.modelId != null && config.modelId != MODEL_ID) add("model_id=${config.modelId}")
                if (config.audioFormat != null && config.audioFormat != AUDIO_FORMAT) {
                    add("audio_format=${config.audioFormat}")
                }
                if (config.sampleRate != null && config.sampleRate != ElevenLabsRealtimeMessageCodec.SAMPLE_RATE) {
                    add("sample_rate=${config.sampleRate}")
                }
                if (config.includeTimestamps == true) add("include_timestamps=true")
                if (config.commitStrategy != null && config.commitStrategy != COMMIT_STRATEGY) {
                    add("commit_strategy=${config.commitStrategy}")
                }
                if (config.vadCommitStrategy == false) add("vad_commit_strategy=false")
            }
            if (mismatches.isNotEmpty()) {
                throw ElevenLabsRealtimeTranscriptionException.Protocol(
                    "ElevenLabs session 설정이 요청과 다릅니다: ${mismatches.joinToString()}",
                )
            }
        }
    }

    companion object {
        /**
         * provider가 보낸 protocol error가 아니라, transport가 죽었을 때 이 client가 붙이는 코드입니다.
         * 재연결 대상인지 판단하는 쪽(`TranscriptionStreamHandler`)이 이 값으로 구분합니다.
         */
        const val CONNECTION_ERROR_CODE = "CONNECTION_ERROR"

        private const val MODEL_ID = "scribe_v2_realtime"

        /** 브라우저가 16 kHz 로 내려왔다 (APP-415). 여기가 안 따라가면 업체가 다른 속도로 읽는다. */
        private const val AUDIO_FORMAT = "pcm_${ElevenLabsRealtimeMessageCodec.SAMPLE_RATE}"
        private const val COMMIT_STRATEGY = "vad"
    }
}
