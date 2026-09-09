package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.MeetingAnalysisSource
import com.heymoa.analysis.application.dto.MeetingReviewSnapshot
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.domain.MeetingStatus
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisPayloadFactory(private val mapper: ObjectMapper, private val properties: AnalysisProperties) {
    fun create(
        requestId: String,
        source: MeetingAnalysisSource,
        review: MeetingReviewSnapshot? = null,
        requestedRegions: List<MeetingAnalysisRegion> = MeetingAnalysisRegion.entries,
        previousRunId: String? = null,
    ): String = mapper.writeValueAsString(
        mapOf(
            "requestId" to requestId,
            "previousRunId" to previousRunId,
            "requestedRegions" to requestedRegions,
            "callbackUrl" to "${properties.ai.callbackBaseUrl}/internal/v1/callbacks/meeting-analyses/$requestId",
            "inputs" to inputs(source, review),
        ),
    )

    /** 회의 분석과 프로젝트 비교가 같은 `inputs` 를 쓴다. nullable 필드는 부재와 구분해 null 을 그대로 둔다. */
    fun inputs(source: MeetingAnalysisSource, review: MeetingReviewSnapshot? = null): JsonNode {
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
        val body = mapOf(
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
        val tree = mapper.valueToTree<JsonNode>(body)
        if (review != null) {
            val snapshot = mapOf(
                "id" to review.id,
                "revision" to review.revision,
                "items" to review.items.map {
                    mapOf(
                        "reference" to mapOf("type" to "REVIEW", "itemId" to it.itemId, "revision" to it.revision),
                        "kind" to it.kind,
                        "content" to it.content,
                        "included" to it.included,
                        "citations" to
                            it.citations.map { citation ->
                                mapOf(
                                    "segmentId" to citation.segmentId,
                                    "role" to citation.role,
                                )
                            },
                        "originalProposalRef" to it.originalProposalRef?.let { original ->
                            mapOf("proposalId" to original.proposalId, "revision" to original.revision)
                        },
                    )
                },
            )
            (tree as com.fasterxml.jackson.databind.node.ObjectNode)
                .set<JsonNode>("reviewSnapshot", mapper.valueToTree(snapshot))
        }
        return tree
    }

    /** 보관용 원본 스냅샷. 같은 원본인지 [sameSource] 로 비교한다. */
    fun sourceSnapshot(source: MeetingAnalysisSource): String = mapper.writeValueAsString(source)

    /** 두 쪽 다 직렬화 뒤 트리로 비교한다. `valueToTree` 는 정수 노드 타입이 달라져 같은 값을 다르게 본다. */
    fun sameSource(storedSnapshot: String, source: MeetingAnalysisSource): Boolean =
        mapper.readTree(storedSnapshot) == mapper.readTree(sourceSnapshot(source))
}
