package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.transcription.infra.TranscriptionProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.util.unit.DataSize
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

@Tag("elevenlabs-smoke")
class ElevenLabsRealtimeTranscriptionSmokeTest {
    @Test
    fun `실제 ElevenLabs가 짧은 한국어 PCM을 전사한다`() {
        val apiKey = requireNotNull(System.getenv("ELEVENLABS_API_KEY"))
        val pcmPath = Path.of(requireNotNull(System.getenv("ELEVENLABS_STT_SMOKE_PCM_PATH")))
        val audio = Files.readAllBytes(pcmPath)
        require(audio.isNotEmpty() && audio.size % 2 == 0) { "smoke PCM은 비어 있지 않은 PCM16이어야 합니다." }
        require(audio.size <= 48_000 * 30) { "smoke PCM은 삼십 초 이하여야 합니다." }
        val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
        val connection = ElevenLabsRealtimeTranscriptionClient(
            jacksonObjectMapper(),
            smokeProperties(apiKey),
        ).connect(events::add)

        try {
            var offset = 0
            while (offset < audio.size) {
                val end = minOf(offset + 4_800, audio.size)
                connection.sendAudio(audio.copyOfRange(offset, end))
                offset = end
            }
            connection.commit()

            assertThat(awaitEvent<ElevenLabsRealtimeTranscriptionEvent.Partial>(events).text).isNotBlank()
            assertThat(
                awaitEvent<ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps>(events).text,
            ).isNotBlank()
        } finally {
            connection.close()
        }
    }

    private fun smokeProperties(apiKey: String) = TranscriptionProperties(
        readyTimeout = Duration.ofMinutes(1),
        websocket = TranscriptionProperties.WebSocketProperties(
            maxBinaryMessageSize = DataSize.ofMegabytes(1),
            maxTextMessageSize = DataSize.ofKilobytes(16),
            idleTimeout = Duration.ofMinutes(1),
            sendTimeLimit = Duration.ofSeconds(10),
            sendBufferSize = DataSize.ofMegabytes(4),
        ),
        elevenlabs = TranscriptionProperties.ElevenLabsProperties(
            apiKey = apiKey,
            endpoint = URI.create("wss://api.elevenlabs.io/v1/speech-to-text/realtime"),
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = Duration.ofSeconds(10),
            vadSilenceThreshold = Duration.ofSeconds(1),
            vadThreshold = 0.4,
        ),
    )

    private inline fun <reified T : ElevenLabsRealtimeTranscriptionEvent> awaitEvent(
        events: LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>,
    ): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            when (val event = events.poll(100, TimeUnit.MILLISECONDS) ?: continue) {
                is T -> return event

                is ElevenLabsRealtimeTranscriptionEvent.Error ->
                    error("ElevenLabs 오류가 발생했습니다: ${event.code}")

                is ElevenLabsRealtimeTranscriptionEvent.Closed ->
                    error("ElevenLabs 연결이 먼저 종료되었습니다: ${event.statusCode}")

                else -> Unit
            }
        }
        error("ElevenLabs ${T::class.simpleName} event를 제한 시간 안에 받지 못했습니다.")
    }
}
