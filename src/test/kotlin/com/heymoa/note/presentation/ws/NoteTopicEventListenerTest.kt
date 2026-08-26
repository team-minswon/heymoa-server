package com.heymoa.note.presentation.ws

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.heymoa.contextclassification.application.dto.ContextCandidateEvidenceProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionProjection
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextClassificationAppliedRangeProjection
import com.heymoa.contextclassification.application.dto.NoteContextCandidateChangedEvent
import com.heymoa.contextclassification.application.dto.NoteContextClassificationBatchAppliedEvent
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.note.application.event.NoteChatLockEvent
import com.heymoa.note.application.event.NoteChatStreamEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Instant

class NoteTopicEventListenerTest :
    DescribeSpec({
        val mapper = NoteTopicMessageMapper(jacksonObjectMapper())

        describe("노트 토픽 메시지로 변환하면") {
            it("전사 final과 recording session 식별자를 유지한다") {
                mapper.from(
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
                ) shouldBe NoteTopicMessage.TranscriptFinal(
                    transcriptionSessionId = SESSION_ID,
                    segmentId = SEGMENT_ID,
                    utteranceId = UTTERANCE_ID,
                    sequence = 1,
                    text = "확정",
                    startedAtMs = 0,
                    endedAtMs = 1_000,
                )
                mapper.from(NoteRecordingStartedEvent(NOTE_ID, SESSION_ID)) shouldBe
                    NoteTopicMessage.RecordingStarted(transcriptionSessionId = SESSION_ID)
            }

            it("챗 token과 message_end JSON을 타입 메시지로 바꾼다") {
                mapper.from(NoteChatStreamEvent(NOTE_ID, "token", """{"delta":"안"}""")) shouldBe
                    NoteTopicMessage.ChatToken(delta = "안")
                mapper.from(
                    NoteChatStreamEvent(
                        NOTE_ID,
                        "message_end",
                        """{"messageId":"m1","content":"안녕하세요"}""",
                    ),
                ) shouldBe NoteTopicMessage.ChatMessageEnd("chat.message_end", "m1", "안녕하세요")
            }

            it("잠금 해제를 nullable 사용자로 표현한다") {
                mapper.from(NoteChatLockEvent(NOTE_ID, CHAT_ID, null)) shouldBe
                    NoteTopicMessage.ChatLock(chatId = CHAT_ID, locked = false, lockedByUserId = null)
            }

            it("후보 변경 event를 REST와 같은 13개 field message로 바꾼다") {
                val event = NoteContextCandidateChangedEvent(
                    eventId = EVENT_ID,
                    noteId = NOTE_ID,
                    changeOrdinal = 2,
                    occurredAt = OCCURRED_AT,
                    candidate = resolvedResultCandidate(),
                )

                mapper.from(event) shouldBe NoteTopicMessage.ContextCandidateChanged(
                    eventId = EVENT_ID,
                    changeOrdinal = 2,
                    occurredAt = "2026-08-25T01:02:03.456Z",
                    candidate = com.heymoa.contextclassification.presentation.api.dto.ContextCandidateRevisionResponse
                        .from(event.candidate),
                )
            }

            it("batch event의 저장 시각과 range appliedAt을 같은 값으로 보낸다") {
                val event = NoteContextClassificationBatchAppliedEvent(
                    eventId = EVENT_ID,
                    noteId = NOTE_ID,
                    occurredAt = OCCURRED_AT,
                    range = ContextClassificationAppliedRangeProjection(
                        runKey = "0J0000000RN42",
                        fromSequence = 25,
                        toSequence = 32,
                        fromStartedAtMs = 10_000,
                        toEndedAtMs = 20_000,
                        applyStatus = ContextClassificationRunStatus.PARTIAL_RECORDED,
                        rawDeltaSaturated = true,
                        semanticUnitSaturated = false,
                        appliedAt = OCCURRED_AT,
                    ),
                )

                val message = mapper.from(event) as NoteTopicMessage.ContextClassificationBatchApplied
                message.occurredAt shouldBe "2026-08-25T01:02:03.456Z"
                message.occurredAt shouldBe message.range.appliedAt
                message.eventId shouldBe EVENT_ID
                message.range.runKey shouldBe "0J0000000RN42"
            }
        }

        describe("토픽으로 발행하면") {
            it("노트 destination으로 보내고 발행 실패를 원래 흐름에 전파하지 않는다") {
                val messagingTemplate = mockk<SimpMessagingTemplate>()
                every { messagingTemplate.convertAndSend(any<String>(), any<Any>()) } just Runs
                val listener = NoteTopicEventListener(messagingTemplate, mapper)

                listener.publish(NoteMeetingEndedEvent(NOTE_ID))

                verify(exactly = 1) {
                    messagingTemplate.convertAndSend("/topic/notes/$NOTE_ID", NoteTopicMessage.MeetingEnded())
                }

                every { messagingTemplate.convertAndSend(any<String>(), any<Any>()) } throws
                    IllegalStateException("broker down")
                listener.publish(NoteMeetingEndedEvent(NOTE_ID))
            }

            it("AFTER_COMMIT이며 트랜잭션 없는 실시간 이벤트도 받는다") {
                val annotation = NoteTopicEventListener::class.java
                    .getDeclaredMethod("publish", com.heymoa.note.application.event.NoteTopicEvent::class.java)
                    .getAnnotation(TransactionalEventListener::class.java)

                annotation.phase shouldBe TransactionPhase.AFTER_COMMIT
                annotation.fallbackExecution shouldBe true
            }

            it("후보 context event 전송 실패도 원래 relay 흐름에 전파하지 않는다") {
                val messagingTemplate = mockk<SimpMessagingTemplate>()
                every { messagingTemplate.convertAndSend(any<String>(), any<Any>()) } throws
                    IllegalStateException("broker down")
                val listener = NoteTopicEventListener(messagingTemplate, mapper)

                listener.publish(
                    NoteContextCandidateChangedEvent(
                        eventId = EVENT_ID,
                        noteId = NOTE_ID,
                        changeOrdinal = 0,
                        occurredAt = OCCURRED_AT,
                        candidate = resolvedResultCandidate(),
                    ),
                )
            }

            it("batch 저장 시각 불변식 위반은 broker 장애처럼 삼키지 않는다") {
                val messagingTemplate = mockk<SimpMessagingTemplate>()
                val listener = NoteTopicEventListener(messagingTemplate, mapper)
                val event = NoteContextClassificationBatchAppliedEvent(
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
                        appliedAt = OCCURRED_AT.plusSeconds(1),
                    ),
                )

                shouldThrow<IllegalStateException> { listener.publish(event) }
                verify(exactly = 0) { messagingTemplate.convertAndSend(any<String>(), any<Any>()) }
            }
        }
    }) {
    companion object {
        private const val NOTE_ID = "0HZX2K7M9Q4AA"
        private const val SESSION_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
        private const val UTTERANCE_ID = "0HZX2K7M9Q4AD"
        private const val CHAT_ID = "0HZX2K7M9Q4AE"
        private const val EVENT_ID = "0HZX2K7M9Q4AF"
        private const val CANDIDATE_ID = "0HZX2K7M9Q4AG"
        private const val QUESTION_ID = "0HZX2K7M9Q4AH"
        private val OCCURRED_AT = Instant.parse("2026-08-25T01:02:03.456789Z")

        private fun resolvedResultCandidate() = ContextCandidateRevisionProjection(
            candidateId = CANDIDATE_ID,
            revision = 1,
            kind = ContextCandidateKind.DECISION,
            status = ContextCandidateStatus.OPEN,
            closeReason = null,
            content = "출시일을 확정했습니다.",
            operation = ContextCandidateOperation.RESOLVE,
            revisionSource = ContextCandidateRevisionSource.LIVE,
            evidenceLinks = listOf(
                ContextCandidateEvidenceProjection(
                    segmentId = SEGMENT_ID,
                    sequence = 8,
                    role = ContextEvidenceRole.SUPPORTS,
                    text = "출시일은 9월 1일입니다.",
                    startedAtMs = 5_000,
                    endedAtMs = 8_000,
                ),
            ),
            createdSequence = 8,
            lastEvidenceSequence = 8,
            aiSemanticRevisionCount = 0,
            resolvesCandidateId = QUESTION_ID,
        )
    }
}
