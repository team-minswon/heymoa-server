package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.application.dto.NoteContextClassificationBatchAppliedEvent
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.core.spec.style.DescribeSpec
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.Instant

class NoteTopicEventListenerFailureTest :
    DescribeSpec({
        // 지키려는 성질은 그대로다 — 발행이 실패해도 원래 흐름(전사 저장 · 회의 종료)이 안 죽는다.
        // 실패하는 대상만 브로커에서 릴레이로 바뀌었고, 이제 그것은 **Valkey 가 죽은 것**을 뜻한다.
        describe("Valkey 발행이 실패하면") {
            it("batch와 전사 final과 회의 종료 흐름에 예외를 전파하지 않는다") {
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } throws IllegalStateException("valkey down")
                val listener = NoteTopicEventListener(
                    relay,
                    NoteTopicMessageMapper(jacksonObjectMapper()),
                )

                shouldNotThrowAny {
                    listener.publish(
                        NoteContextClassificationBatchAppliedEvent(
                            eventId = EVENT_ID,
                            noteId = NOTE_ID,
                            occurredAt = OCCURRED_AT,
                            range = ContextClassificationAppliedRangeProjection(
                                runKey = "0J0000000RN42",
                                fromSequence = 25,
                                toSequence = 32,
                                fromStartedAtMs = 10_000,
                                toEndedAtMs = 20_000,
                                applyStatus = ContextClassificationRunStatus.APPLIED,
                                rawDeltaSaturated = false,
                                semanticUnitSaturated = false,
                                appliedAt = OCCURRED_AT,
                            ),
                        ),
                    )
                    listener.publish(
                        NoteTranscriptFinalEvent(
                            NOTE_ID,
                            SESSION_ID,
                            SEGMENT_ID,
                            UTTERANCE_ID,
                            1,
                            "확정",
                            0,
                            1_000,
                        ),
                    )
                    listener.publish(NoteMeetingEndedEvent(NOTE_ID))
                }

                verify(exactly = 1) {
                    relay.publish(NOTE_ID, any<NoteTopicMessage.ContextClassificationBatchApplied>())
                }
                verify(exactly = 1) { relay.publish(NOTE_ID, any<NoteTopicMessage.TranscriptFinal>()) }
                verify(exactly = 1) { relay.publish(NOTE_ID, any<NoteTopicMessage.MeetingEnded>()) }
            }
        }
    }) {
    companion object {
        private const val NOTE_ID = "0HZX2K7M9Q4AA"
        private const val SESSION_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
        private const val UTTERANCE_ID = "0HZX2K7M9Q4AD"
        private const val EVENT_ID = "0HZX2K7M9Q4AF"
        private val OCCURRED_AT = Instant.parse("2026-08-25T01:02:03.456789Z")
    }
}
