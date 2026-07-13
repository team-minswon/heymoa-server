package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.AudioFormat
import com.heymoa.transcription.application.dto.TranscriptSegmentResult
import com.heymoa.transcription.application.dto.TranscriptionStreamEvent
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify

class TranscriptionStreamHandlerTest :
    DescribeSpec({
        val userId = "0HZX2K7M9Q4AA"
        val sessionId = "0HZX2K7M9Q4AB"
        val format = AudioFormat("audio/webm", 48_000, 1)

        fun fixture(order: MutableList<String> = mutableListOf()): Fixture {
            val lifecycle = mockk<TranscriptionSessionLifecycleHandler>()
            val persistence = mockk<PersistFinalTranscriptHandler>()
            val sttClient = mockk<StreamingSttClient>()
            val stt = mockk<StreamingSttConnection>()
            val archive = mockk<AudioArchive>()
            val sink = mockk<AudioArchiveSink>()
            val callback = slot<(StreamingSttEvent) -> Unit>()
            every { lifecycle.activate(userId, sessionId) } answers {
                order += "activate"
                ActivatedTranscriptionSession(sessionId, format)
            }
            every { archive.open(sessionId, format) } answers {
                order += "archive-open"
                sink
            }
            every { sttClient.open(sessionId, format, capture(callback)) } answers {
                order += "stt-open"
                stt
            }
            every { sink.write(any()) } just Runs
            every { sink.complete() } answers { order += "archive-complete" }
            every { sink.abort() } just Runs
            every { stt.send(any()) } just Runs
            every { stt.finish() } answers { order += "finish" }
            every { stt.abort() } just Runs
            every { lifecycle.complete(sessionId) } answers {
                order += "session-complete"
                mockk()
            }
            every { lifecycle.interrupt(any(), any()) } just Runs
            return Fixture(
                TranscriptionStreamHandler(lifecycle, persistence, sttClient, archive),
                lifecycle,
                persistence,
                stt,
                callback,
                order,
            )
        }

        describe("전사 stream을 연결하면") {
            it("활성화와 resource 초기화 후 connected를 보낸다") {
                val fixture = fixture()

                fixture.handler.connect(userId, sessionId) { fixture.order += it::class.simpleName!! }

                fixture.order.shouldContainExactly("activate", "archive-open", "stt-open", "Connected")
            }

            it("partial은 저장하지 않고 final은 저장 반환 후 전달한다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } answers {
                    fixture.order += "persist"
                    TranscriptSegmentResult("0HZX2K7M9Q4AC", sessionId, 1, "확정", 0, 100)
                }
                fixture.handler.connect(userId, sessionId) { event ->
                    if (event is TranscriptionStreamEvent.Partial) fixture.order += "partial"
                    if (event is TranscriptionStreamEvent.Final) fixture.order += "final"
                }

                fixture.callback.captured(StreamingSttEvent.Partial("key", "부분"))
                fixture.callback.captured(StreamingSttEvent.Final("key", "확정", 0, 100))

                fixture.order.takeLast(3).shouldContainExactly("partial", "persist", "final")
            }

            it("persistence 실패 시 final 없이 INTERNAL_ERROR로 중단한다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws IllegalStateException("db")
                val events = mutableListOf<TranscriptionStreamEvent>()
                fixture.handler.connect(userId, sessionId, events::add)

                fixture.callback.captured(StreamingSttEvent.Final("key", "확정"))

                events.last().shouldBeInstanceOf<TranscriptionStreamEvent.Error>()
                verify {
                    fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
                }
            }

            it("동일 세션 두 번째 연결을 거부한다") {
                val fixture = fixture()
                fixture.handler.connect(userId, sessionId) {}

                shouldThrow<DuplicateTranscriptionConnectionException> {
                    fixture.handler.connect(userId, sessionId) {}
                }
            }
        }

        describe("전사 stream을 끝내면") {
            it("finish와 archive 및 session 완료 후 completed를 보낸다") {
                val fixture = fixture()
                fixture.handler.connect(userId, sessionId) {
                    if (it is TranscriptionStreamEvent.Completed) fixture.order += "completed"
                }

                fixture.handler.stop(sessionId)

                fixture.order.takeLast(4).shouldContainExactly(
                    "finish",
                    "archive-complete",
                    "session-complete",
                    "completed",
                )
            }

            it("finish 중 final 저장 실패는 세션을 완료하지 않는다") {
                val fixture = fixture()
                every { fixture.persistence(any()) } throws IllegalStateException("db")
                every { fixture.stt.finish() } answers {
                    fixture.callback.captured(StreamingSttEvent.Final("key", "확정"))
                }
                fixture.handler.connect(userId, sessionId) {}

                fixture.handler.stop(sessionId)

                verify(exactly = 0) { fixture.lifecycle.complete(sessionId) }
                verify {
                    fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.INTERNAL_ERROR)
                }
            }

            it("연결 종료는 provider와 archive를 중단하고 세션을 INTERRUPTED로 만든다") {
                val fixture = fixture()
                fixture.handler.connect(userId, sessionId) {}

                fixture.handler.disconnect(sessionId)

                verify { fixture.lifecycle.interrupt(sessionId, TranscriptionSessionEndReason.CLIENT_DISCONNECTED) }
            }
        }
    }) {
    private data class Fixture(
        val handler: TranscriptionStreamHandler,
        val lifecycle: TranscriptionSessionLifecycleHandler,
        val persistence: PersistFinalTranscriptHandler,
        val stt: StreamingSttConnection,
        val callback: io.mockk.CapturingSlot<(StreamingSttEvent) -> Unit>,
        val order: MutableList<String>,
    )
}
