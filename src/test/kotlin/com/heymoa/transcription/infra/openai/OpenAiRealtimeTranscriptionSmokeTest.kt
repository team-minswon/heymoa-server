package com.heymoa.transcription.infra.openai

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

@Tag("openai-smoke")
class OpenAiRealtimeTranscriptionSmokeTest {
    @Test
    fun `실제 OpenAI가 짧은 한국어 PCM을 전사한다`() {
        val apiKey = requireNotNull(System.getenv("OPENAI_API_KEY"))
        val pcmPath = Path.of(requireNotNull(System.getenv("OPENAI_STT_SMOKE_PCM_PATH")))
        val audio = Files.readAllBytes(pcmPath)
        require(audio.isNotEmpty() && audio.size % 2 == 0) { "smoke PCM은 비어 있지 않은 PCM16이어야 합니다." }
        require(audio.size <= 48_000 * 30) { "smoke PCM은 삼십 초 이하여야 합니다." }
        val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
        val connection = OpenAiRealtimeTranscriptionClient(
            jacksonObjectMapper(),
            smokeProperties(apiKey),
        ).connect(events::add)

        try {
            var offset = 0
            while (offset < audio.size) {
                val end = minOf(offset + 9_600, audio.size)
                connection.appendAudio(audio.copyOfRange(offset, end))
                offset = end
            }
            connection.commit()

            assertThat(awaitEvent<OpenAiRealtimeTranscriptionEvent.Delta>(events).delta).isNotBlank()
            assertThat(awaitEvent<OpenAiRealtimeTranscriptionEvent.Completed>(events).transcript).isNotBlank()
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
        openai = TranscriptionProperties.OpenAiProperties(
            apiKey = apiKey,
            endpoint = URI.create("wss://api.openai.com/v1/realtime"),
            delay = OpenAiTranscriptionDelay.LOW,
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = Duration.ofSeconds(10),
            maxCommitAudioDuration = Duration.ofSeconds(15),
        ),
    )

    private inline fun <reified T : OpenAiRealtimeTranscriptionEvent> awaitEvent(
        events: LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>,
    ): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            when (val event = events.poll(100, TimeUnit.MILLISECONDS) ?: continue) {
                is T -> return event
                is OpenAiRealtimeTranscriptionEvent.Failed -> error("OpenAI 전사가 실패했습니다: ${event.code}")
                is OpenAiRealtimeTranscriptionEvent.Error -> error("OpenAI 오류가 발생했습니다: ${event.code}")
                is OpenAiRealtimeTranscriptionEvent.Closed -> error("OpenAI 연결이 먼저 종료되었습니다: ${event.statusCode}")
                else -> Unit
            }
        }
        error("OpenAI ${T::class.simpleName} event를 제한 시간 안에 받지 못했습니다.")
    }
}
