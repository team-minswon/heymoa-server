package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingAssigneeReference
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisSchema
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.time.ZoneId

@Component
class MeetingAnalysisPayloadFactory(private val mapper: ObjectMapper, private val properties: AnalysisProperties) {
    private val analysisZone = ZoneId.of("Asia/Seoul")

    /**
     * 요청은 매번 모든 영역이고 이전 실행을 재사용하지 않는다. nullable 필드는 부재와 구분해 null 을 그대로 둔다.
     * [requestedBy] 와 `workspaceId` 는 AI 가 서버 내부 지식 조회에 쓰는 권한 문맥이라 결과를 바꾸지 않아 `inputs` 밖에 둔다.
     */
    fun create(requestId: String, source: MeetingAnalysisSource, requestedBy: String): String {
        val facts = source.contents
        val ended = source.meetingStatus == MeetingStatus.ENDED
        val names = facts.participants.associate { it.participantId to it.name }
        val labels = facts.labelAssignments.associate { it.label to it.participantId }
        val speakers = linkedMapOf<String, String?>()
        val utterances = facts.utterances.map { utterance ->
            // 화자 id 는 지정과 무관하게 라벨이다. AI 담당이 라벨을 가리키면 서버가 조회 때 그 노트의 화자 지정으로 푼다
            val speaker = utterance.speakerLabel?.let { "${MeetingAssigneeReference.LABEL_PREFIX}$it" }
            if (speaker != null) speakers[speaker] = labels[utterance.speakerLabel]?.let { names[it] }
            mapOf(
                "id" to utterance.segmentId,
                "sequence" to utterance.sequence,
                "text" to utterance.text,
                "speakerId" to speaker,
                "startedAtMs" to utterance.startedAtMs,
            )
        }
        val proposals = facts.proposals.map { proposal ->
            mapOf(
                "reference" to mapOf("proposalId" to proposal.proposalId, "revision" to proposal.revision),
                "kind" to proposal.kind,
                "content" to proposal.content,
                "status" to proposal.status,
                "closeReason" to proposal.closeReason,
                "citations" to proposal.citations.map { mapOf("segmentId" to it.segmentId, "role" to it.role) },
                "resolves" to proposal.resolvesProposalId?.let { targetId ->
                    val target = facts.proposals.single { it.proposalId == targetId }
                    mapOf("proposalId" to targetId, "revision" to target.revision)
                },
            )
        }
        val inputs = mapOf(
            "noteId" to source.noteId,
            "projectId" to source.projectId,
            "read" to mapOf(
                "transcriptRevision" to null, "speakerRevision" to null, "speakerSourceRevision" to null,
                "boundarySequence" to if (ended) facts.utterances.maxOfOrNull { it.sequence } ?: 0L else null,
                "meetingEnded" to ended, "complete" to true, "consistent" to true,
                "speakersProcessed" to (facts.diarization?.outcome == DiarizationOutcome.SUCCEEDED),
                "speakerSourceSegmentIds" to facts.diarization?.speakerSourceSegmentIds,
                "applyOrderKnown" to facts.applyOrderKnown,
                "applies" to facts.runs.map {
                    mapOf(
                        "runId" to it.runId,
                        "fromSequence" to it.fromSequence,
                        "toSequence" to it.toSequence,
                        "status" to it.status,
                    )
                },
            ),
            "proposals" to proposals,
            "utterances" to utterances,
            "speakers" to speakers.map { (id, name) -> mapOf("id" to id, "name" to name) },
            "analysisDate" to source.meetingEndedAt?.atZone(analysisZone)?.toLocalDate()?.toString(),
            "approvalVersion" to source.approvalVersion,
            "participants" to facts.participants.mapNotNull { participant ->
                val owner = participant.userId?.let { AssigneeType.USER to it }
                    ?: participant.guestId?.let { AssigneeType.GUEST to it }
                owner?.let { (type, id) -> mapOf("type" to type, "id" to id, "name" to participant.name) }
            }.distinct(),
            "agendas" to facts.agendas.map { mapOf("agendaId" to it.agendaId, "content" to it.content) },
        )
        return mapper.writeValueAsString(
            mapOf(
                "requestId" to requestId,
                "workspaceId" to source.workspaceId,
                "requestedBy" to requestedBy,
                "requestedRegions" to MeetingAnalysisSchema.LEGACY_REGIONS,
                "callbackUrl" to "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/meeting-analyses/$requestId",
                "inputs" to inputs,
            ),
        )
    }
}
