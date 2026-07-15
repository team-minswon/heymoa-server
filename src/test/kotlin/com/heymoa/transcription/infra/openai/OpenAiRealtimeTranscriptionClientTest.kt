package com.heymoa.transcription.infra.openai

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.support.openai.MockOpenAiRealtimeServer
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

class OpenAiRealtimeTranscriptionClientTest :
    DescribeSpec({
        describe("OpenAI realtime transcription WebSocket을 연결하면") {
            it("Bearer 인증과 한국어 PCM session update를 보낸다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()

                    client(server).connect(events::add).use { }

                    val request = server.takeRequest()
                    request.getHeader("Authorization") shouldBe "Bearer test-key"
                    request.requestUrl?.queryParameter("intent") shouldBe "transcription"
                    request.requestUrl?.queryParameter("model") shouldBe null
                    val update = jacksonObjectMapper().readTree(server.takeMessage())
                    update.path("type").asText() shouldBe "session.update"
                    update.at("/session/type").asText() shouldBe "transcription"
                    update.at("/session/audio/input/format/type").asText() shouldBe "audio/pcm"
                    update.at("/session/audio/input/format/rate").asInt() shouldBe 24_000
                    update.at("/session/audio/input/transcription/model").asText() shouldBe "gpt-realtime-whisper"
                    update.at("/session/audio/input/transcription/language").asText() shouldBe "ko"
                    update.at("/session/audio/input/transcription/delay").asText() shouldBe "low"
                    update.at("/session/audio/input/turn_detection").isNull shouldBe true
                }
            }

            it("PCM을 Base64 append하고 수동 commit한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val connection = client(server).connect {}
                    server.takeMessage()

                    connection.appendAudio(byteArrayOf(0, 1, 2, 3))
                    connection.commit()

                    jacksonObjectMapper().readTree(server.takeMessage()).apply {
                        path("type").asText() shouldBe "input_audio_buffer.append"
                        path("audio").asText() shouldBe "AAECAw=="
                    }
                    jacksonObjectMapper().readTree(server.takeMessage()).path("type").asText() shouldBe
                        "input_audio_buffer.commit"
                    connection.close()
                }
            }

            it("commit item과 delta 및 completed를 파싱한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    server.takeMessage()
                    drainReadiness(events)

                    server.sendJson("""{"type":"input_audio_buffer.committed","item_id":"item-1"}""")
                    server.sendJson(
                        """{"type":"conversation.item.input_audio_transcription.delta","item_id":"item-1","delta":"안녕"}""",
                    )
                    server.sendJson(
                        """{"type":"conversation.item.input_audio_transcription.completed","item_id":"item-1","transcript":"안녕하세요"}""",
                    )

                    listOf(await(events), await(events), await(events)).shouldContainExactly(
                        OpenAiRealtimeTranscriptionEvent.AudioCommitted("item-1"),
                        OpenAiRealtimeTranscriptionEvent.Delta("item-1", "안녕"),
                        OpenAiRealtimeTranscriptionEvent.Completed("item-1", "안녕하세요"),
                    )
                }
            }

            it("failed와 일반 error를 terminal event로 파싱한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    server.takeMessage()
                    drainReadiness(events)

                    server.sendJson(
                        """{"type":"conversation.item.input_audio_transcription.failed","item_id":"item-1","event_id":"evt-1","error":{"code":"audio_error","message":"failed"}}""",
                    )
                    server.sendJson(
                        """{"type":"error","event_id":"evt-2","error":{"code":"server_error","message":"broken"}}""",
                    )

                    await(events) shouldBe OpenAiRealtimeTranscriptionEvent.Failed(
                        "item-1",
                        "evt-1",
                        "audio_error",
                        "failed",
                    )
                    await(events) shouldBe OpenAiRealtimeTranscriptionEvent.Error("evt-2", "server_error", "broken")
                }
            }

            it("알 수 없는 non-terminal event는 무시한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    server.takeMessage()
                    drainReadiness(events)

                    server.sendJson("""{"type":"rate_limits.updated"}""")

                    events.poll(200, TimeUnit.MILLISECONDS) shouldBe null
                }
            }

            it("사용 이벤트의 필수 필드가 없으면 protocol failure로 종료한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    server.takeMessage()
                    drainReadiness(events)

                    server.sendJson(
                        """{"type":"conversation.item.input_audio_transcription.delta","item_id":"item-1"}""",
                    )

                    val failed = await(events) as OpenAiRealtimeTranscriptionEvent.Error
                    failed.code shouldBe "PROTOCOL_ERROR"
                    failed.message shouldStartWith "OpenAI protocol"
                }
            }

            it("session updated가 오지 않으면 오 초 내 연결을 실패시킨다") {
                MockOpenAiRealtimeServer(acknowledgeSessionUpdate = false).use { server ->
                    server.start()

                    shouldThrow<OpenAiRealtimeTranscriptionException.Connection> {
                        client(server, connectTimeout = Duration.ofMillis(100)).connect {}
                    }
                }
            }

            it("session 준비 오류의 OpenAI code와 message를 연결 예외에 보존한다") {
                MockOpenAiRealtimeServer(
                    acknowledgeSessionUpdate = false,
                    sessionUpdateError = "invalid_request_error" to "Unknown transcription model",
                ).use { server ->
                    server.start()

                    val exception = shouldThrow<OpenAiRealtimeTranscriptionException.Connection> {
                        client(server, connectTimeout = Duration.ofSeconds(1)).connect {}
                    }

                    exception.message shouldContain "invalid_request_error"
                    exception.message shouldContain "Unknown transcription model"
                }
            }

            it("비정상 close를 Closed event로 전달한다") {
                MockOpenAiRealtimeServer().use { server ->
                    server.start()
                    val events = LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>()
                    client(server).connect(events::add)
                    server.takeMessage()
                    drainReadiness(events)

                    server.closeSocket(1011, "upstream")

                    await(events) shouldBe OpenAiRealtimeTranscriptionEvent.Closed(1011, "upstream")
                }
            }
        }
    }) {
    companion object {
        private fun client(server: MockOpenAiRealtimeServer, connectTimeout: Duration = Duration.ofSeconds(5)) =
            OpenAiRealtimeTranscriptionClient(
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
                    openai = TranscriptionProperties.OpenAiProperties(
                        apiKey = "test-key",
                        endpoint = server.endpoint(),
                        delay = OpenAiTranscriptionDelay.LOW,
                        connectTimeout = connectTimeout,
                        finalDrainTimeout = Duration.ofSeconds(10),
                        maxCommitAudioDuration = Duration.ofSeconds(15),
                    ),
                ),
            )

        private fun drainReadiness(events: LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>) {
            await(events) shouldBe OpenAiRealtimeTranscriptionEvent.SessionCreated
            await(events) shouldBe OpenAiRealtimeTranscriptionEvent.SessionUpdated
        }

        private fun await(
            events: LinkedBlockingQueue<OpenAiRealtimeTranscriptionEvent>,
        ): OpenAiRealtimeTranscriptionEvent = events.poll(3, TimeUnit.SECONDS) ?: error("OpenAI event를 받지 못했습니다.")
    }
}
