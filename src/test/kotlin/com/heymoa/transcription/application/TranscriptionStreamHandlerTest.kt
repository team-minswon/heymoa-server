package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.PersistTranscriptSegmentCommand
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.infra.TranscriptionMetrics
import com.heymoa.transcription.infra.TranscriptionProperties
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionClient
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionConnection
import com.heymoa.transcription.infra.openai.OpenAiRealtimeTranscriptionEvent
import com.heymoa.transcription.infra.openai.OpenAiTranscriptionDelay
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.springframework.util.unit.DataSize
import java.net.URI
import java.time.Duration

class TranscriptionStreamHandlerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"

        fun fixture(
            drainTimeout: Duration = Duration.ofMillis(50),
            order: MutableList<String> = mutableListOf(),
        ): Fixture {
            val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
            val persistence = mockk<PersistTranscriptSegmentHandler>()
            val client = mockk<OpenAiRealtimeTranscriptionClient>()
            val connection = mockk<OpenAiRealtimeTranscriptionConnection>()
            val metrics = mockk<TranscriptionMetrics>(relaxed = true)
            val callback = slot<(OpenAiRealtimeTranscriptionEvent) -> Unit>()
            every { lifecycle.requireConnectable(userId, sessionId) } answers { order += "authorize" }
            every { lifecycle.activate(userId, sessionId) } answers {
                order += "activate"
                ActivatedTranscriptionSession(sessionId)
            }
            every { lifecycle.complete(sessionId) } answers {
                order += "complete"
                mockk()
            }
            every { lifecycle.interrupt(any(), any()) } just Runs
            every { client.connect(capture(callback)) } answers {
                order += "openai"
                connection
            }
            every { connection.appendAudio(any()) } just Runs
            every { connection.commit() } just Runs
            every { connection.close() } just Runs
            every { persistence(any()) } answers {
                val command = firstArg<PersistTranscriptSegmentCommand>()
                order += "persist-${command.sequence}"
                TranscriptSegmentResult(
                    segmentId = "0HZX2K7M9Q4A${command.sequence}",
                    transcriptionSessionId = command.sessionId,
                    sequence = command.sequence,
                    text = command.text.trim(),
                    startedAtMs = command.startedAtMs,
                    endedAtMs = command.endedAtMs,
                )
            }
            val handler = TranscriptionStreamHandler(
                lifecycle,
                persistence,
                client,
                properties(drainTimeout),
                metrics,
            )
            return Fixture(handler, lifecycle, persistence, connection, callback, order)
        }

        fun Fixture.connect(
            events: MutableList<TranscriptionStreamEvent> = mutableListOf(),
        ): MutableList<TranscriptionStreamEvent> {
            handler.connect(userId, sessionId) {
                order += it::class.simpleName!!
                events += it
            }
            return events
        }

        fun Fixture.commitItem(itemId: String, audio: ByteArray = byteArrayOf(0, 0)) {
            handler.receiveAudio(sessionId, audio)
            handler.commit(sessionId)
            callback.captured(OpenAiRealtimeTranscriptionEvent.AudioCommitted(itemId))
        }

        describe("OpenAI 전사 stream은") {
            it("OpenAI 준비와 DB 활성화 뒤 connected를 보낸다") {
                val fixture = fixture()

                fixture.connect()

                fixture.order.shouldContainExactly("authorize", "openai", "activate", "Connected")
            }

            it("delta를 utterance별 누적 snapshot partial로 보낸다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.commitItem("item-1")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Delta("item-1", "안녕"))
                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Delta("item-1", "하세요"))

                events.filterIsInstance<TranscriptionStreamEvent.Partial>().map { it.text }
                    .shouldContainExactly("안녕", "안녕하세요")
            }

            it("final은 DB 저장 반환 뒤에만 보낸다") {
                val fixture = fixture()
                fixture.connect()
                fixture.commitItem("item-1")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "확정"))

                fixture.order.takeLast(2).shouldContainExactly("persist-1", "Final")
            }

            it("서로 다른 item의 completed 역순을 sequence 순으로 보낸다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.commitItem("item-1")
                fixture.commitItem("item-2")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-2", "둘"))
                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "하나"))

                events.filterIsInstance<TranscriptionStreamEvent.Final>().map { it.sequence }
                    .shouldContainExactly(1, 2)
            }

            it("동일 item의 중복 completed를 무시한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.commitItem("item-1")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "확정"))
                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "확정"))

                verify(exactly = 1) { fixture.persistence(any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Final>().size shouldBe 1
            }

            it("빈 completed는 저장하거나 final로 보내지 않는다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.commitItem("item-1")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "   "))

                verify(exactly = 0) { fixture.persistence(any()) }
                events.filterIsInstance<TranscriptionStreamEvent.Final>().size shouldBe 0
            }

            it("browser commit은 빈 buffer에서 OpenAI commit을 보내지 않는다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.commit(sessionId)

                verify(exactly = 0) { fixture.connection.commit() }
            }

            it("이 초 PCM 경계에서 큰 frame을 나누고 강제 commit한다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.receiveAudio(sessionId, ByteArray(96_002))

                verify { fixture.connection.appendAudio(match { it.size == 96_000 }) }
                verify { fixture.connection.appendAudio(match { it.size == 2 }) }
                verify(exactly = 1) { fixture.connection.commit() }
            }

            it("홀수 byte와 빈 frame을 client protocol error로 중단한다") {
                listOf(byteArrayOf(), byteArrayOf(0)).forEach { audio ->
                    val fixture = fixture()
                    val events = fixture.connect()

                    fixture.handler.receiveAudio(sessionId, audio)

                    verify {
                        fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_PROTOCOL_ERROR)
                    }
                    events.last() shouldBe TranscriptionStreamEvent.Error(
                        TranscriptionStreamEvent.Code.INVALID_AUDIO_FRAME,
                        "PCM 오디오 frame은 비어 있지 않은 짝수 byte여야 합니다.",
                    )
                }
            }

            it("stop은 남은 buffer commit과 drain 뒤 session을 완료한다") {
                val fixture = fixture()
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))
                every { fixture.connection.commit() } answers {
                    fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.AudioCommitted("item-1"))
                    fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "확정"))
                }

                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.complete(sessionId) }
                events.last() shouldBe TranscriptionStreamEvent.Completed(sessionId)
            }

            it("stop drain timeout은 OPENAI_ERROR로 중단한다") {
                val fixture = fixture(drainTimeout = Duration.ofMillis(5))
                val events = fixture.connect()
                fixture.handler.receiveAudio(sessionId, byteArrayOf(0, 0))

                fixture.handler.stop(sessionId)

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.OPENAI_ERROR) }
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                    "전사 완료 응답을 기다리는 중 시간이 초과되었습니다.",
                )
            }

            it("disconnect는 OpenAI를 닫고 CLIENT_DISCONNECTED로 중단한다") {
                val fixture = fixture()
                fixture.connect()

                fixture.handler.disconnect(sessionId)

                verify { fixture.connection.close() }
                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED) }
            }

            it("OpenAI failed와 error 및 비정상 close를 OPENAI_ERROR로 중단한다") {
                val providerEvents = listOf(
                    OpenAiRealtimeTranscriptionEvent.Failed("item-1", "event-1", "failed", "detail"),
                    OpenAiRealtimeTranscriptionEvent.Error("event-1", "error", "detail"),
                    OpenAiRealtimeTranscriptionEvent.Closed(1011, "upstream"),
                )
                providerEvents.forEach { providerEvent ->
                    val fixture = fixture()
                    val events = fixture.connect()

                    fixture.callback.captured(providerEvent)

                    verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.OPENAI_ERROR) }
                    events.last() shouldBe TranscriptionStreamEvent.Error(
                        TranscriptionStreamEvent.Code.OPENAI_TRANSCRIPTION_FAILED,
                        "실시간 전사 처리에 실패했습니다.",
                    )
                }
            }

            it("DB 저장 실패는 final 없이 INTERNAL_ERROR로 중단한다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws IllegalStateException("db")
                val events = fixture.connect()
                fixture.commitItem("item-1")

                fixture.callback.captured(OpenAiRealtimeTranscriptionEvent.Completed("item-1", "확정"))

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR) }
                events.filterIsInstance<TranscriptionStreamEvent.Final>().size shouldBe 0
                events.last() shouldBe TranscriptionStreamEvent.Error(
                    TranscriptionStreamEvent.Code.INTERNAL_ERROR,
                    "확정 전사를 저장하지 못했습니다.",
                )
            }

            it("같은 session의 두 번째 connection을 거부한다") {
                val fixture = fixture()
                fixture.connect()

                shouldThrow<DuplicateTranscriptionConnectionException> {
                    fixture.handler.connect(userId, sessionId) {}
                }
            }
        }
    }) {
    private data class Fixture(
        val handler: TranscriptionStreamHandler,
        val lifecycle: TranscriptionSessionLifecycleHandler,
        val persistence: PersistTranscriptSegmentHandler,
        val connection: OpenAiRealtimeTranscriptionConnection,
        val callback: io.mockk.CapturingSlot<(OpenAiRealtimeTranscriptionEvent) -> Unit>,
        val order: MutableList<String>,
    )

    companion object {
        private fun properties(drainTimeout: Duration) = TranscriptionProperties(
            readyTimeout = Duration.ofMinutes(1),
            websocket = TranscriptionProperties.WebSocketProperties(
                DataSize.ofMegabytes(1),
                DataSize.ofKilobytes(16),
                Duration.ofMinutes(1),
                Duration.ofSeconds(5),
                DataSize.ofMegabytes(1),
            ),
            openai = TranscriptionProperties.OpenAiProperties(
                "test-key",
                URI("wss://api.openai.com/v1/realtime"),
                OpenAiTranscriptionDelay.LOW,
                Duration.ofSeconds(5),
                drainTimeout,
                Duration.ofSeconds(2),
            ),
        )
    }
}
