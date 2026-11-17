package com.heymoa.transcription.infra.soniox

import com.heymoa.shared.infra.TranscriptionProperties
import com.heymoa.support.soniox.MockSonioxRealtimeServer
import com.heymoa.transcription.application.dto.RealtimeTranscriptionEvent
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Bindable
import org.springframework.util.unit.DataSize
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.net.URI
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class SonioxRealtimeTranscriptionClientIT {
    private lateinit var server: MockSonioxRealtimeServer

    @BeforeEach
    fun setUp() {
        server = MockSonioxRealtimeServer().also { it.start() }
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @Test
    fun `연결 직후 설정을 보내고 세션이 연 레이트를 싣는다`() {
        client().connect(sampleRate = 16_000, channelCount = 1) {}

        val config = server.takeConfig()
        config.path("api_key").asString() shouldBe "test-key"
        config.path("model").asString() shouldBe "stt-rt-v5"
        config.path("audio_format").asString() shouldBe "pcm_s16le"
        config.path("sample_rate").asInt() shouldBe 16_000
        config.path("num_channels").asInt() shouldBe 1
        config.path("enable_endpoint_detection").asBoolean() shouldBe true
        config.path("enable_speaker_diarization").asBoolean() shouldBe true
    }

    @Test
    fun `오디오를 binary frame 으로 보낸다`() {
        val connection = client().connect(16_000, 1) {}
        server.takeConfig()

        connection.sendAudio(byteArrayOf(1, 2, 3, 4))

        server.takeAudio() shouldBe byteArrayOf(1, 2, 3, 4)
    }

    @Test
    fun `토큰과 종료 응답을 이벤트로 올린다`() {
        val events = LinkedBlockingQueue<RealtimeTranscriptionEvent>()
        val connection = client().connect(16_000, 1) { events.add(it) }
        server.takeConfig()

        server.emitTokens(mapOf("text" to "오늘", "start_ms" to 0, "end_ms" to 400, "is_final" to true))
        val tokens = await(events) as RealtimeTranscriptionEvent.Tokens
        tokens.tokens.single().text shouldBe "오늘"

        // 업체의 종료 신호는 빈 frame 입니다. finalize 는 <fin> 만 오고 스트림이 안 끝납니다
        connection.finish()
        server.takeText() shouldBe ""

        server.emitFinished()
        await(events) shouldBe RealtimeTranscriptionEvent.Finished
    }

    @Test
    fun `토큰 응답은 들은 곳을 보낸 곳까지 올리고 오류 응답은 살아 있다는 표시만 한다`() {
        val events = LinkedBlockingQueue<RealtimeTranscriptionEvent>()
        val connection = client().connect(16_000, 1) { events.add(it) }
        server.takeConfig()
        connection.sendAudio(ByteArray(3_200))
        server.takeAudio()
        server.emitTokens(mapOf("text" to "오늘", "start_ms" to 0, "end_ms" to 100, "is_final" to true))
        await(events)

        connection.sendAudio(ByteArray(3_200))
        server.takeAudio()
        server.emitError(503, "unavailable")
        await(events)

        connection.answeredAudioBytes() shouldBe 3_200
        connection.sentAudioBytes() shouldBe 6_400
        connection.unansweredAudioBytes() shouldBe 0
    }

    @Test
    fun `업체 오류를 코드와 함께 올린다`() {
        val events = LinkedBlockingQueue<RealtimeTranscriptionEvent>()
        client().connect(16_000, 1) { events.add(it) }
        server.takeConfig()

        server.emitError(401, "invalid api key")

        (await(events) as RealtimeTranscriptionEvent.Error).code shouldBe "401"
    }

    @Test
    fun `소켓이 닫히면 Closed 를 올린다`() {
        val events = LinkedBlockingQueue<RealtimeTranscriptionEvent>()
        client().connect(16_000, 1) { events.add(it) }
        server.takeConfig()

        // 1006 은 예약 코드라 보낼 수 없습니다
        server.closeSocket(1011, "upstream")

        (await(events) as RealtimeTranscriptionEvent.Closed).statusCode shouldBe 1011
    }

    @Test
    fun `매달린 업체에 보내면 시한에서 연결 오류로 끝난다`() {
        val connection = client(sendTimeout = Duration.ofMillis(500)).connect(16_000, 1) {}
        server.takeConfig()
        server.hang()

        val failure = CompletableFuture.supplyAsync {
            runCatching { repeat(5_000) { connection.sendAudio(ByteArray(32_000)) } }.exceptionOrNull()
        }.get(20, TimeUnit.SECONDS)

        failure.shouldBeInstanceOf<SonioxRealtimeTranscriptionException.Connection>()
    }

    private fun await(events: LinkedBlockingQueue<RealtimeTranscriptionEvent>) =
        requireNotNull(events.poll(3, TimeUnit.SECONDS)) { "Soniox 이벤트를 받지 못했습니다." }

    private fun client(sendTimeout: Duration = Duration.ofSeconds(2)) =
        SonioxRealtimeTranscriptionClient(jacksonObjectMapper(), properties(sendTimeout))

    private fun properties(sendTimeout: Duration) = TranscriptionProperties(
        readyTimeout = Duration.ofMinutes(1),
        websocket = TranscriptionProperties.WebSocketProperties(
            DataSize.ofMegabytes(1),
            DataSize.ofKilobytes(16),
            Duration.ofMinutes(1),
            Duration.ofSeconds(5),
            DataSize.ofMegabytes(1),
        ),
        watchdog = TranscriptionProperties.WatchdogProperties(
            interval = Duration.ofMinutes(1),
            abandonAfter = Duration.ofMinutes(5),
        ),
        soniox = TranscriptionProperties.SonioxProperties(
            apiKey = "test-key",
            endpoint = server.endpoint(),
            model = "stt-rt-v5",
            connectTimeout = Duration.ofSeconds(5),
            finalDrainTimeout = Duration.ofSeconds(10),
            keepalive = TranscriptionProperties.KeepaliveProperties(
                idleAfter = Duration.ofSeconds(8),
                maxIdle = Duration.ofMinutes(5),
            ),
            endpointDetection = TranscriptionProperties.EndpointDetectionProperties(
                latencyAdjustmentLevel = 1,
                sensitivity = 0.3,
                maxDelay = Duration.ofMillis(1_500),
            ),
            sendTimeout = sendTimeout,
        ),
        audio = TranscriptionProperties.AudioProperties(
            bucket = "",
            region = "ap-northeast-2",
            flushInterval = Duration.ofSeconds(5),
            flushBytes = DataSize.ofMegabytes(1),
            bufferLimit = DataSize.ofMegabytes(5),
        ),
    )
}
