package com.heymoa.note.presentation.ws

import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.event.NoteTranscriptFinalEvent
import com.heymoa.note.application.event.NoteTranscriptPartialEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.shared.application.dto.MeetingAnalysisFlow
import com.heymoa.shared.application.dto.ProposalCitationProjection
import com.heymoa.shared.application.dto.ProposalRevisionProjection
import com.heymoa.shared.application.dto.TranscriptAnalysisRunRangeProjection
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.NoteAgendasChangedEvent
import com.heymoa.shared.application.event.NoteTopicEvent
import com.heymoa.shared.application.event.ProposalChangedEvent
import com.heymoa.shared.application.event.RelationChangedEvent
import com.heymoa.shared.application.event.TranscriptAnalysisRunAppliedEvent
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalRevisionSource
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.RelationKey
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import io.kotest.core.spec.style.DescribeSpec
import io.kotest.matchers.shouldBe
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.time.Instant

/**
 * 노트 토픽 메시지의 와이어 JSON 을 **이동 전 코드가 만든 값**으로 못박는다 (APP-970).
 *
 * 이 메시지는 Valkey 를 지나므로 롤링 배포 중 신구 버전이 같은 JSON 을 주고받는다. 고정 파일
 * `note-topic/messages.jsonl` 은 응답 DTO 를 메시지 전용 타입으로 바꾸기 **전** 코드로 만들었고,
 * 한 줄이 이벤트 하나에 대응한다. 필드 이름·순서·값이 바뀌면 이 시험이 빨개진다.
 */
class NoteTopicMessageWireFixtureTest :
    DescribeSpec({
        val mapper = jacksonObjectMapper()
        val converter = NoteTopicMessageMapper()
        val lines = NoteTopicMessageWireFixtureTest::class.java
            .getResourceAsStream("/note-topic/messages.jsonl")!!
            .bufferedReader()
            .readLines()
            .filter { it.isNotBlank() }
        val events = wireSampleEvents()

        describe("노트 토픽 메시지의 와이어 JSON 은") {
            it("고정 파일이 이벤트 표본과 한 줄씩 대응한다") {
                lines.size shouldBe events.size
            }

            it("신 코드의 직렬화가 고정 파일과 글자까지 같다") {
                events.zip(lines).forEach { (event, line) ->
                    mapper.writeValueAsString(converter.from(event)) shouldBe line
                }
            }

            it("고정 파일을 읽으면 이벤트에서 만든 메시지와 같은 객체가 된다") {
                events.zip(lines).forEach { (event, line) ->
                    val read = mapper.readValue(line, NoteTopicMessage::class.java)
                    read shouldBe converter.from(event)
                    mapper.writeValueAsString(read) shouldBe line
                }
            }
        }
    })

/** 메시지 종류마다 하나 이상. null 이 있는 값과 없는 값을 모두 싣는다. */
internal fun wireSampleEvents(): List<NoteTopicEvent> {
    val noteId = "0HZX2K7M9Q4AA"
    val startedAt = Instant.parse("2026-10-07T01:00:00.123Z")
    val occurredAt = Instant.parse("2026-10-07T01:02:03.456Z")
    val citation = ProposalCitationProjection(
        segmentId = "0HZX2K7M9Q4AC",
        sequence = 7,
        role = CitationRole.SUPPORTS,
        text = "근거 발화",
        startedAtMs = 1_000,
        endedAtMs = 2_500,
        metadata = "{\"k\":1}",
    )
    fun revision(closed: Boolean) = ProposalRevisionProjection(
        proposalId = "0HZX2K7M9Q4AP",
        revision = 3,
        kind = ProposalKind.DECISION,
        status = if (closed) ProposalStatus.CLOSED else ProposalStatus.OPEN,
        closeReason = if (closed) ProposalCloseReason.RESOLVED else null,
        content = "결정 내용",
        operation = if (closed) ProposalOperationKind.RESOLVE else ProposalOperationKind.AMEND,
        revisionSource = ProposalRevisionSource.LIVE,
        citations = if (closed) emptyList() else listOf(citation),
        originSequence = 5,
        lastCitedSequence = 7,
        aiSemanticRevisionCount = 2,
        resolvesProposalId = if (closed) "0HZX2K7M9Q4AQ" else null,
        metadata = "{}",
    )
    fun range(status: TranscriptAnalysisRunStatus) = TranscriptAnalysisRunRangeProjection(
        runId = "0HZX2K7M9Q4AR",
        fromSequence = 1,
        toSequence = 9,
        fromStartedAtMs = 0,
        toEndedAtMs = 9_000,
        applyStatus = status,
        rawDeltaSaturated = true,
        semanticUnitSaturated = false,
        appliedAt = occurredAt,
    )
    return listOf(
        NoteTranscriptPartialEvent(noteId, "0HZX2K7M9Q4AB", "0HZX2K7M9Q4AD", "확정", "대기"),
        NoteTranscriptFinalEvent(noteId, "0HZX2K7M9Q4AB", "0HZX2K7M9Q4AC", "0HZX2K7M9Q4AD", 1, "확정", 0, 1_000),
        NoteMeetingStartedEvent(noteId, MeetingStatus.IN_PROGRESS, startedAt, 0, null),
        NoteMeetingEndedEvent(noteId, MeetingStatus.ENDED, startedAt, 61_000, null),
        NoteRecordingStartedEvent(noteId, "0HZX2K7M9Q4AB", MeetingStatus.IN_PROGRESS, startedAt, 1_000, startedAt),
        NoteRecordingStoppedEvent(noteId, "0HZX2K7M9Q4AB", MeetingStatus.PAUSED, startedAt, 2_000, null),
        ProposalChangedEvent(noteId, occurredAt, revision(closed = false)),
        ProposalChangedEvent(noteId, occurredAt, revision(closed = true)),
        TranscriptAnalysisRunAppliedEvent(noteId, occurredAt, range(TranscriptAnalysisRunStatus.APPLIED)),
        TranscriptAnalysisRunAppliedEvent(noteId, occurredAt, range(TranscriptAnalysisRunStatus.PARTIAL_RECORDED)),
        MeetingAnalysisChangedEvent(
            noteId,
            occurredAt,
            MeetingAnalysisFlow(
                MeetingAnalysisFlowStatus.ANALYZING,
                listOf(
                    MeetingAnalysisFlow.Region(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegionState.SUCCEEDED),
                    MeetingAnalysisFlow.Region(MeetingAnalysisRegion.RELATIONS, MeetingAnalysisRegionState.PENDING),
                ),
            ),
        ),
        RelationChangedEvent(
            noteId,
            occurredAt,
            listOf(
                RelationChangedEvent.Change(RelationKey("0HZX2K7M9Q4AP", "0HZX2K7M9Q4AQ", "SUPPORTS"), true),
                RelationChangedEvent.Change(RelationKey("0HZX2K7M9Q4AQ", "0HZX2K7M9Q4AP", "CONFLICTS"), false),
            ),
        ),
        NoteAgendasChangedEvent(noteId, occurredAt),
    )
}
