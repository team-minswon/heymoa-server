package com.heymoa.transcription.infra.elevenlabs

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.support.elevenlabs.MockElevenLabsRealtimeServer
import com.heymoa.transcription.infra.TranscriptionProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.springframework.util.unit.DataSize
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class ElevenLabsRealtimeTranscriptionClientTest :
    DescribeSpec({
        describe("ElevenLabs realtime transcription WebSocket을 연결하면") {
            it("API key 인증과 한국어 PCM VAD query를 사용한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()

                    client(server).connect {}.use { }

                    val request = server.takeRequest()
                    request.getHeader("xi-api-key") shouldBe "test-key"
                    request.requestUrl?.queryParameter("model_id") shouldBe "scribe_v2_realtime"
                    request.requestUrl?.queryParameter("audio_format") shouldBe "pcm_24000"
                    request.requestUrl?.queryParameter("language_code") shouldBe "ko"
                    request.requestUrl?.queryParameter("commit_strategy") shouldBe "vad"
                    request.requestUrl?.queryParameter("include_timestamps") shouldBe "false"
                    request.requestUrl?.queryParameter("vad_silence_threshold_secs") shouldBe "1.0"
                    request.requestUrl?.queryParameter("vad_threshold") shouldBe "0.4"
                }
            }

            it("PCM을 Base64 chunk로 보내고 빈 audio commit을 보낸다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val connection = client(server).connect {}

                    connection.sendAudio(byteArrayOf(0, 1, 2, 3))
                    connection.commit()

                    jacksonObjectMapper().readTree(server.takeMessage()).apply {
                        path("message_type").asText() shouldBe "input_audio_chunk"
                        path("audio_base_64").asText() shouldBe "AAECAw=="
                        path("commit").asBoolean() shouldBe false
                        path("sample_rate").asInt() shouldBe 24_000
                    }
                    jacksonObjectMapper().readTree(server.takeMessage()).apply {
                        path("message_type").asText() shouldBe "input_audio_chunk"
                        path("audio_base_64").asText() shouldBe ""
                        path("commit").asBoolean() shouldBe true
                    }
                    connection.close()
                }
            }

            it("partial과 committed 및 timestamp final을 파싱한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    drainReadiness(events)

                    server.sendJson("""{"message_type":"partial_transcript","text":"안녕"}""")
                    server.sendJson("""{"message_type":"committed_transcript","text":"안녕하세요"}""")
                    server.sendJson(
                        """{"message_type":"committed_transcript_with_timestamps","text":"안녕하세요","words":[]}""",
                    )

                    listOf(await(events), await(events), await(events)).shouldContainExactly(
                        ElevenLabsRealtimeTranscriptionEvent.Partial("안녕"),
                        ElevenLabsRealtimeTranscriptionEvent.Committed("안녕하세요"),
                        ElevenLabsRealtimeTranscriptionEvent.CommittedWithTimestamps("안녕하세요"),
                    )
                }
            }

            it("session started의 협상 설정이 요청과 다르면 연결을 거부한다") {
                MockElevenLabsRealtimeServer(
                    sessionConfig = mapOf(
                        "sample_rate" to 16_000,
                        "audio_format" to "pcm_16000",
                        "vad_commit_strategy" to false,
                    ),
                ).use { server ->
                    server.start()

                    val exception = shouldThrow<ElevenLabsRealtimeTranscriptionException.Connection> {
                        client(server).connect {}
                    }

                    exception.message shouldContain "session 설정이 요청과 다릅니다"
                }
            }

            it("provider error를 code와 message로 파싱한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    drainReadiness(events)

                    server.sendJson("""{"message_type":"quota_exceeded","error":"quota exhausted"}""")

                    await(events) shouldBe ElevenLabsRealtimeTranscriptionEvent.Error(
                        "quota_exceeded",
                        "quota exhausted",
                    )
                }
            }

            it("알 수 없는 non-terminal event는 무시한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    drainReadiness(events)

                    server.sendJson("""{"message_type":"future_event"}""")

                    events.poll(200, TimeUnit.MILLISECONDS) shouldBe null
                }
            }

            it("사용 event의 필수 필드가 없으면 protocol failure로 종료한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    drainReadiness(events)

                    server.sendJson("""{"message_type":"partial_transcript"}""")

                    val failed = await(events) as ElevenLabsRealtimeTranscriptionEvent.Error
                    failed.code shouldBe "PROTOCOL_ERROR"
                    failed.message shouldStartWith "ElevenLabs protocol"
                }
            }

            it("session started가 오지 않으면 제한 시간 안에 연결을 실패시킨다") {
                MockElevenLabsRealtimeServer(acknowledgeSessionStarted = false).use { server ->
                    server.start()

                    shouldThrow<ElevenLabsRealtimeTranscriptionException.Connection> {
                        client(server, connectTimeout = Duration.ofMillis(100)).connect {}
                    }
                }
            }

            it("session 준비 오류의 code와 message를 연결 예외에 보존한다") {
                MockElevenLabsRealtimeServer(
                    acknowledgeSessionStarted = false,
                    sessionStartError = "auth_error" to "invalid api key",
                ).use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()

                    val exception = shouldThrow<ElevenLabsRealtimeTranscriptionException.Connection> {
                        client(server, connectTimeout = Duration.ofSeconds(1)).connect(events::add)
                    }

                    exception.message shouldContain "auth_error"
                    exception.message shouldContain "invalid api key"
                    events.poll(100, TimeUnit.MILLISECONDS) shouldBe null
                }
            }

            it("비정상 close를 Closed event로 전달한다") {
                MockElevenLabsRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    drainReadiness(events)

                    server.closeSocket(1011, "upstream")

                    await(events) shouldBe ElevenLabsRealtimeTranscriptionEvent.Closed(1011, "upstream")
                }
            }
        }
    }) {
    companion object {
        private fun client(server: MockElevenLabsRealtimeServer, connectTimeout: Duration = Duration.ofSeconds(5)) =
            ElevenLabsRealtimeTranscriptionClient(
                jacksonObjectMapper(),
                TranscriptionProperties(
                    readyTimeout = Duration.ofMinutes(1),
                    websocket = TranscriptionProperties.WebSocketProperties(
                        maxBinaryMessageSize = DataSize.ofMegabytes(1),
                        maxTextMessageSize = DataSize.ofKilobytes(16),
                        idleTimeout = Duration.ofMinutes(1),
                        sendTimeLimit = Duration.ofSeconds(5),
                        sendBufferSize = DataSize.ofMegabytes(1),
                    ),
                    elevenlabs = TranscriptionProperties.ElevenLabsProperties(
                        apiKey = "test-key",
                        endpoint = server.endpoint(),
                        connectTimeout = connectTimeout,
                        finalDrainTimeout = Duration.ofSeconds(10),
                        vadSilenceThreshold = Duration.ofSeconds(1),
                        vadThreshold = 0.4,
                    ),
                ),
            )

        private fun drainReadiness(events: LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>) {
            val started = await(events) as ElevenLabsRealtimeTranscriptionEvent.SessionStarted
            started.sessionId shouldBe "session-test"
            started.config.sampleRate shouldBe 24_000
        }

        private fun await(
            events: LinkedBlockingQueue<ElevenLabsRealtimeTranscriptionEvent>,
        ): ElevenLabsRealtimeTranscriptionEvent =
            events.poll(3, TimeUnit.SECONDS) ?: error("ElevenLabs event를 받지 못했습니다.")
    }
}
