package com.heymoa.note.presentation.ws

import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionResponse
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.dto.ProposalCitationProjection
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.ProposalChangedEvent
import com.heymoa.shared.application.event.TranscriptAnalysisRunAppliedEvent
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalRevisionSource
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant

class NoteTopicEventListenerTest :
    DescribeSpec({
        val mapper = NoteTopicMessageMapper()
        val json = jacksonObjectMapper()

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

            it("회의 뒤 분석 변경 event를 흐름 상태와 영역 진행만 실은 message로 바꾼다") {
                val flow = MeetingAnalysisFlow(
                    MeetingAnalysisFlowStatus.ANALYZING,
                    listOf(
                        MeetingAnalysisFlow.Region(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegionState.SUCCEEDED),
                    ),
                )

                mapper.from(
                    MeetingAnalysisChangedEvent(NOTE_ID, Instant.parse("2026-08-25T01:02:03.456Z"), flow),
                ) shouldBe
                    NoteTopicMessage.MeetingAnalysisChanged(
                        occurredAt = "2026-08-25T01:02:03.456Z",
                        status = MeetingAnalysisFlowStatus.ANALYZING,
                        regions = listOf(
                            NoteTopicMessage.MeetingAnalysisChanged.Region(
                                MeetingAnalysisRegion.SUMMARY,
                                MeetingAnalysisRegionState.SUCCEEDED,
                            ),
                        ),
                    )
            }

            it("후보 변경 event를 REST와 같은 13개 field message로 바꾼다") {
                val event = ProposalChangedEvent(
                    noteId = NOTE_ID,
                    occurredAt = OCCURRED_AT,
                    proposal = resolvedResultCandidate(),
                )

                val message = mapper.from(event) as NoteTopicMessage.ProposalChanged
                message.occurredAt shouldBe "2026-08-25T01:02:03.456Z"
                // 메시지 전용 타입이 REST 응답과 같은 와이어 형태를 유지하는지 JSON 으로 맞댄다.
                json.writeValueAsString(message.proposal) shouldBe
                    json.writeValueAsString(ProposalRevisionResponse.from(event.proposal))
            }

            it("batch event의 저장 시각과 range appliedAt을 같은 값으로 보낸다") {
                val event = TranscriptAnalysisRunAppliedEvent(
                    noteId = NOTE_ID,
                    occurredAt = OCCURRED_AT,
                    range = TranscriptAnalysisRunRangeProjection(
                        runId = "0J0000000RN42",
                        fromSequence = 25,
                        toSequence = 32,
                        fromStartedAtMs = 10_000,
                        toEndedAtMs = 20_000,
                        applyStatus = TranscriptAnalysisRunStatus.PARTIAL_RECORDED,
                        rawDeltaSaturated = true,
                        semanticUnitSaturated = false,
                        appliedAt = OCCURRED_AT,
                    ),
                )

                val message = mapper.from(event) as NoteTopicMessage.TranscriptAnalysisRunApplied
                message.occurredAt shouldBe "2026-08-25T01:02:03.456Z"
                message.occurredAt shouldBe message.range.appliedAt
                message.range.runId shouldBe "0J0000000RN42"
            }
        }

        describe("토픽으로 발행하면") {
            // destination 문자열(`/topic/notes/{id}`)은 이제 릴레이 안에 있다. 그것을 지키는 책임은
            // `NoteTopicRelayIT` 의 `다른 노트의 프레임은 안 섞인다` 가 이어받았다.
            it("노트 id를 실어 릴레이로 보내고 발행 실패를 원래 흐름에 전파하지 않는다") {
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } just Runs
                val listener = NoteTopicEventListener(relay, mapper)

                listener.publish(NoteMeetingEndedEvent(NOTE_ID))

                verify(exactly = 1) { relay.publish(NOTE_ID, NoteTopicMessage.MeetingEnded()) }

                every { relay.publish(any(), any()) } throws IllegalStateException("valkey down")
                listener.publish(NoteMeetingEndedEvent(NOTE_ID))
            }

            it("AFTER_COMMIT이며 트랜잭션 없는 실시간 이벤트도 받는다") {
                val annotation = NoteTopicEventListener::class.java
                    .getDeclaredMethod("publish", com.heymoa.shared.application.event.NoteTopicEvent::class.java)
                    .getAnnotation(TransactionalEventListener::class.java)

                annotation.phase shouldBe TransactionPhase.AFTER_COMMIT
                annotation.fallbackExecution shouldBe true
            }

            it("후보 context event 전송 실패도 원래 relay 흐름에 전파하지 않는다") {
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } throws IllegalStateException("valkey down")
                val listener = NoteTopicEventListener(relay, mapper)

                listener.publish(
                    ProposalChangedEvent(
                        noteId = NOTE_ID,
                        occurredAt = OCCURRED_AT,
                        proposal = resolvedResultCandidate(),
                    ),
                )
            }

            it("batch 저장 시각 불변식 위반은 broker 장애처럼 삼키지 않는다") {
                val relay = mockk<NoteTopicRelay>()
                val listener = NoteTopicEventListener(relay, mapper)
                val event = TranscriptAnalysisRunAppliedEvent(
                    noteId = NOTE_ID,
                    occurredAt = OCCURRED_AT,
                    range = TranscriptAnalysisRunRangeProjection(
                        runId = "0J0000000RN42",
                        fromSequence = 25,
                        toSequence = 32,
                        fromStartedAtMs = 10_000,
                        toEndedAtMs = 20_000,
                        applyStatus = TranscriptAnalysisRunStatus.APPLIED,
                        rawDeltaSaturated = false,
                        semanticUnitSaturated = false,
                        appliedAt = OCCURRED_AT.plusSeconds(1),
                    ),
                )

                shouldThrow<IllegalStateException> { listener.publish(event) }
                verify(exactly = 0) { relay.publish(any(), any()) }
            }
        }
    }) {
    companion object {
        private const val NOTE_ID = "0HZX2K7M9Q4AA"
        private const val SESSION_ID = "0HZX2K7M9Q4AB"
        private const val SEGMENT_ID = "0HZX2K7M9Q4AC"
        private const val UTTERANCE_ID = "0HZX2K7M9Q4AD"
        private const val CHAT_ID = "0HZX2K7M9Q4AE"
        private const val CANDIDATE_ID = "0HZX2K7M9Q4AG"
        private const val QUESTION_ID = "0HZX2K7M9Q4AH"
        private val OCCURRED_AT = Instant.parse("2026-08-25T01:02:03.456789Z")

        private fun resolvedResultCandidate() = ProposalRevisionProjection(
            proposalId = CANDIDATE_ID,
            revision = 1,
            kind = ProposalKind.DECISION,
            status = ProposalStatus.OPEN,
            closeReason = null,
            content = "출시일을 확정했습니다.",
            operation = ProposalOperationKind.RESOLVE,
            revisionSource = ProposalRevisionSource.LIVE,
            citations = listOf(
                ProposalCitationProjection(
                    segmentId = SEGMENT_ID,
                    sequence = 8,
                    role = CitationRole.SUPPORTS,
                    text = "출시일은 9월 1일입니다.",
                    startedAtMs = 5_000,
                    endedAtMs = 8_000,
                    metadata = "{}",
                ),
            ),
            originSequence = 8,
            lastCitedSequence = 8,
            aiSemanticRevisionCount = 0,
            resolvesProposalId = QUESTION_ID,
            metadata = "{}",
        )
    }
}
