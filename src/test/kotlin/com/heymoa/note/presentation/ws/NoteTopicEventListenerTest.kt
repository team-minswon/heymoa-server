package com.heymoa.note.presentation.ws

import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.proposal.application.dto.ProposalChangedEvent
import com.heymoa.proposal.application.dto.ProposalCitationProjection
import com.heymoa.proposal.application.dto.ProposalRevisionProjection
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.proposal.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalOperationKind
import com.heymoa.proposal.domain.ProposalRevisionSource
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.longs.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class NoteTopicEventListenerTest :
    DescribeSpec({
        val mapper = NoteTopicMessageMapper()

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

            it("후보 변경 event를 REST와 같은 13개 field message로 바꾼다") {
                val event = ProposalChangedEvent(
                    noteId = NOTE_ID,
                    occurredAt = OCCURRED_AT,
                    proposal = resolvedResultCandidate(),
                )

                mapper.from(event) shouldBe NoteTopicMessage.ProposalChanged(
                    occurredAt = "2026-08-25T01:02:03.456Z",
                    proposal = com.heymoa.proposal.presentation.api.dto.ProposalRevisionResponse
                        .from(event.proposal),
                )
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
                val listener = NoteTopicEventListener(relay, mapper, Runnable::run)

                listener.publish(NoteMeetingEndedEvent(NOTE_ID))

                verify(exactly = 1) { relay.publish(NOTE_ID, NoteTopicMessage.MeetingEnded()) }

                every { relay.publish(any(), any()) } throws IllegalStateException("valkey down")
                listener.publish(NoteMeetingEndedEvent(NOTE_ID))
            }

            // APP-743. 발행을 녹음 잠금 밖 스레드로 넘겨도 한 노트의 partial·final 은 들어온 순서대로 Valkey 에 닿아야 한다
            it("릴레이가 느려도 기다리지 않고, 들어온 순서대로 발행한다") {
                val sent = CopyOnWriteArrayList<NoteTopicMessage>()
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } answers {
                    Thread.sleep(50)
                    sent += secondArg<NoteTopicMessage>()
                }
                val listener = NoteTopicEventListener(relay, mapper)
                val events = listOf(
                    NoteTranscriptPartialEvent(NOTE_ID, SESSION_ID, UTTERANCE_ID, "", "안"),
                    NoteTranscriptPartialEvent(NOTE_ID, SESSION_ID, UTTERANCE_ID, "", "안녕"),
                    NoteTranscriptFinalEvent(NOTE_ID, SESSION_ID, SEGMENT_ID, UTTERANCE_ID, 1, "안녕", 0, 400),
                    NoteTranscriptPartialEvent(NOTE_ID, SESSION_ID, "0HZX2K7M9Q4AF", "", "다음"),
                )

                val startedAt = System.nanoTime()
                events.forEach(listener::publish)
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt) shouldBeLessThan 50L

                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                while (sent.size < events.size && System.nanoTime() < deadline) Thread.sleep(10)
                sent shouldContainExactly events.map(mapper::from)
            }

            // codex 적대 리뷰 P2. 줄이 밀릴 때 종류를 안 가리고 버리면 final·녹음 종료까지 잃는다
            it("발행이 밀리면 partial 만 버리고 final 과 상태는 줄에 둔다") {
                val valkeyBack = CountDownLatch(1)
                val sent = CopyOnWriteArrayList<NoteTopicMessage>()
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } answers {
                    valkeyBack.await(5, TimeUnit.SECONDS)
                    sent += secondArg<NoteTopicMessage>()
                }
                val listener = NoteTopicEventListener(relay, mapper)
                val final = NoteTranscriptFinalEvent(NOTE_ID, SESSION_ID, SEGMENT_ID, UTTERANCE_ID, 1, "안녕", 0, 400)

                repeat(2_000) {
                    listener.publish(NoteTranscriptPartialEvent(NOTE_ID, SESSION_ID, UTTERANCE_ID, "", "안"))
                }
                listener.publish(final)
                listener.publish(NoteMeetingEndedEvent(NOTE_ID))
                valkeyBack.countDown()
                listener.close()

                sent.filterIsInstance<NoteTopicMessage.TranscriptPartial>().size shouldBeLessThan 2_000
                sent.takeLast(2) shouldContainExactly listOf(mapper.from(final), NoteTopicMessage.MeetingEnded())
            }

            it("AFTER_COMMIT이며 트랜잭션 없는 실시간 이벤트도 받는다") {
                val annotation = NoteTopicEventListener::class.java
                    .getDeclaredMethod("publish", com.heymoa.note.application.event.NoteTopicEvent::class.java)
                    .getAnnotation(TransactionalEventListener::class.java)

                annotation.phase shouldBe TransactionPhase.AFTER_COMMIT
                annotation.fallbackExecution shouldBe true
            }

            it("후보 context event 전송 실패도 원래 relay 흐름에 전파하지 않는다") {
                val relay = mockk<NoteTopicRelay>()
                every { relay.publish(any(), any()) } throws IllegalStateException("valkey down")
                val listener = NoteTopicEventListener(relay, mapper, Runnable::run)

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
                val listener = NoteTopicEventListener(relay, mapper, Runnable::run)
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
