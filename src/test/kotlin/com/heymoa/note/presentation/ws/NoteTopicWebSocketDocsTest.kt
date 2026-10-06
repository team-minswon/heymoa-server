package com.heymoa.note.presentation.ws

import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRegionState
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisFlowResponse
import com.heymoa.note.presentation.ws.dto.NoteSubscriptionRejectedMessage
import com.heymoa.note.presentation.ws.dto.NoteTopicMessage
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalOperationKind
import com.heymoa.proposal.domain.ProposalRevisionSource
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.proposal.presentation.api.dto.ProposalCitationResponse
import com.heymoa.proposal.presentation.api.dto.ProposalRevisionResponse
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisApplyStatus
import com.heymoa.proposal.presentation.api.dto.TranscriptAnalysisRunRangeResponse
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.asyncapi.AsyncApiContract
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

class NoteTopicWebSocketDocsTest {
    private val objectMapper = jacksonObjectMapper()
    private val contract = AsyncApiContract.load()

    @Test
    fun `실제 노트 토픽 DTO 직렬화가 AsyncAPI message schema와 일치한다`() {
        noteTopicMessages().forEach { (name, message) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(message))
        }
    }

    @Test
    fun `노트 토픽의 모든 JSON example이 자기 schema와 일치한다`() {
        noteTopicMessages().forEach { (name) ->
            contract.assertJsonMessage(name, objectMapper.writeValueAsString(contract.messageExample(name)))
        }
    }

    @Test
    fun `노트 토픽 destination이 실제 발행 경로와 일치한다`() {
        contract.assertChannelAddress("noteTopic", "/topic/notes/{noteId}")
    }

    /**
     * **거절은 노트 토픽이 아니라 사용자 queue 로 간다.** 거절당한 구독은 서버에 등록되지
     * 않았으므로 그 destination 으로는 아무것도 못 보내고, ERROR 프레임은 Spring 이 세션을
     * 닫아서 쓸 수 없다.
     */
    @Test
    fun `구독 거절 통지가 계약과 일치한다`() {
        val rejected = NoteSubscriptionRejectedMessage(
            noteId = DocsFixtures.NOTE_ID,
            reason = NoteSubscriptionRejectedMessage.Reason.NOT_MEMBER,
        )

        contract.assertJsonMessage("NoteSubscriptionRejected", objectMapper.writeValueAsString(rejected))
        contract.assertJsonMessage(
            "NoteSubscriptionRejected",
            objectMapper.writeValueAsString(contract.messageExample("NoteSubscriptionRejected")),
        )
        contract.assertChannelAddress("noteSubscriptionFeedback", NoteSubscriptionRejectedMessage.DESTINATION_WITH_USER)
    }

    private fun noteTopicMessages(): List<Pair<String, NoteTopicMessage>> = listOf(
        "NoteTranscriptPartialEvent" to NoteTopicMessage.TranscriptPartial(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            utteranceId = DocsFixtures.SEGMENT_ID,
            confirmedText = "오늘 회의에서는",
            pendingText = " 온보딩",
        ),
        "NoteTranscriptFinalEvent" to NoteTopicMessage.TranscriptFinal(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
            segmentId = DocsFixtures.SEGMENT_ID,
            utteranceId = DocsFixtures.NOTE_ID,
            sequence = 1,
            text = "오늘 회의에서는 출시 일정을 논의했습니다.",
            startedAtMs = 0,
            endedAtMs = 8_230,
        ),
        "NoteMeetingStartedEvent" to NoteTopicMessage.MeetingStarted(),
        "NoteMeetingEndedEvent" to NoteTopicMessage.MeetingEnded(),
        "NoteRecordingStartedEvent" to NoteTopicMessage.RecordingStarted(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "NoteRecordingStoppedEvent" to NoteTopicMessage.RecordingStopped(
            transcriptionSessionId = DocsFixtures.SESSION_ID,
        ),
        "ProposalChanged" to NoteTopicMessage.ProposalChanged(
            occurredAt = "2026-08-25T01:02:03.456Z",
            proposal = ProposalRevisionResponse(
                proposalId = DocsFixtures.NOTE_ID,
                revision = 1,
                operation = ProposalOperationKind.RESOLVE,
                revisionSource = ProposalRevisionSource.LIVE,
                kind = ProposalKind.DECISION,
                status = ProposalStatus.OPEN,
                closeReason = null,
                content = "출시일을 확정했습니다.",
                createdSequence = 8,
                lastEvidenceSequence = 8,
                aiSemanticRevisionCount = 0,
                resolvesProposalId = DocsFixtures.PROJECT_ID,
                citations = listOf(
                    ProposalCitationResponse(
                        segmentId = DocsFixtures.SEGMENT_ID,
                        sequence = 8,
                        startedAtMs = 5_000,
                        endedAtMs = 8_000,
                        text = "출시일은 9월 1일입니다.",
                        role = CitationRole.SUPPORTS,
                    ),
                ),
            ),
        ),
        "MeetingAnalysisChanged" to NoteTopicMessage.MeetingAnalysisChanged(
            occurredAt = "2026-08-25T01:02:03.456Z",
            status = MeetingAnalysisFlowStatus.ANALYZING,
            regions = listOf(
                MeetingAnalysisFlowResponse.RegionResponse(
                    MeetingAnalysisRegion.SUMMARY,
                    MeetingAnalysisRegionState.SUCCEEDED,
                ),
                MeetingAnalysisFlowResponse.RegionResponse(
                    MeetingAnalysisRegion.RELATIONS,
                    MeetingAnalysisRegionState.PENDING,
                ),
            ),
        ),
        "RelationChanged" to NoteTopicMessage.RelationChanged(
            occurredAt = "2026-08-25T01:02:03.456Z",
            relations = listOf(
                NoteTopicMessage.RelationChanged.Relation("0K9GVJT2C4Q2A", "0K9GVJT2C4Q2B", "SUPPORTS", true),
                NoteTopicMessage.RelationChanged.Relation("0K9GVJT2C4Q2B", "0K9GVJT2C4Q2C", "SUPPORTS", false),
            ),
        ),
        "TranscriptAnalysisRunApplied" to NoteTopicMessage.TranscriptAnalysisRunApplied(
            occurredAt = "2026-08-25T01:02:03.456Z",
            range = TranscriptAnalysisRunRangeResponse(
                runId = "0J0000000RN42",
                applyStatus = TranscriptAnalysisApplyStatus.PARTIAL_RECORDED,
                fromSequence = 25,
                toSequence = 32,
                fromStartedAtMs = 10_000,
                toEndedAtMs = 20_000,
                rawDeltaSaturated = true,
                semanticUnitSaturated = false,
                appliedAt = "2026-08-25T01:02:03.456Z",
            ),
        ),
    )
}
