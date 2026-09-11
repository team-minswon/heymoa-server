package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisPayloadFactory(private val mapper: ObjectMapper, private val properties: AnalysisProperties) {
    /** 요청은 매번 모든 영역이고 이전 실행을 재사용하지 않는다. nullable 필드는 부재와 구분해 null 을 그대로 둔다. */
    fun create(requestId: String, source: MeetingAnalysisSource): String {
        val facts = source.contents
        val ended = source.meetingStatus == MeetingStatus.ENDED
        val names = facts.participants.associate { it.participantId to it.name }
        val labels = facts.labelAssignments.associate { it.label to it.participantId }
        val speakers = linkedMapOf<String, String?>()
        val utterances = facts.utterances.map { utterance ->
            val participant = utterance.assignedParticipantId ?: labels[utterance.speakerLabel]
            val speaker = participant?.let { "participant:$it" } ?: utterance.speakerLabel?.let { "label:$it" }
            if (speaker != null) speakers[speaker] = participant?.let { names[it] }
            mapOf(
                "id" to utterance.segmentId,
                "sequence" to utterance.sequence,
                "text" to utterance.text,
                "speakerId" to speaker,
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
        )
        return mapper.writeValueAsString(
            mapOf(
                "requestId" to requestId,
                "previousRunId" to null,
                "requestedRegions" to MeetingAnalysisRegion.entries,
                "callbackUrl" to "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/meeting-analyses/$requestId",
                "inputs" to inputs,
            ),
        )
    }
}
