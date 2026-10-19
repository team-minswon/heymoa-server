package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentKnowledgeSource
import com.heymoa.analysis.application.dto.KnowledgeNodeOrigin
import com.heymoa.project.application.dto.TraversedKnowledgeRelation
import com.heymoa.project.presentation.api.dto.ProjectKnowledgeEvidenceResponse.OriginalProposalReferenceResponse
import com.heymoa.project.presentation.api.dto.ProjectKnowledgePageResponse
import com.heymoa.project.presentation.api.dto.TraversedItemResponse
import com.heymoa.project.presentation.api.dto.TraversedRelationResponse
import com.heymoa.shared.domain.ProposalKind
import java.time.Instant

data class AgentKnowledgeSourceResponse(
    val approvalVersion: Long,
    val item: TraversedItemResponse,
    val relations: ProjectKnowledgePageResponse<TraversedRelationResponse>,
    val evidence: ProjectKnowledgePageResponse<Evidence>,
    val origins: ProjectKnowledgePageResponse<Origin>,
) {
    data class Evidence(
        val segmentId: String,
        val noteId: String,
        val text: String,
        val atMs: Long?,
        val speaker: AgentSpeakerResponse?,
    )
    data class Origin(
        val sourceItemId: String,
        val revision: Long,
        val kind: ProposalKind,
        val content: String,
        val noteId: String?,
        val noteTitle: String?,
        val approvedAt: Instant,
        val endedAt: Instant?,
        val originalProposal: OriginalProposalReferenceResponse?,
    ) {
        companion object {
            fun from(origin: KnowledgeNodeOrigin) = Origin(
                origin.itemId, origin.revision, origin.kind, origin.content, origin.noteId, origin.noteTitle,
                origin.approvedAt, origin.endedAt,
                origin.originalProposalRef?.let { OriginalProposalReferenceResponse(it.proposalId, it.revision) },
            )
        }
    }
    companion object {
        fun from(result: AgentKnowledgeSource) = AgentKnowledgeSourceResponse(
            result.approvalVersion,
            TraversedItemResponse.from(result.item),
            ProjectKnowledgePageResponse.from(result.relations) {
                TraversedRelationResponse.from(TraversedKnowledgeRelation(1, it))
            },
            ProjectKnowledgePageResponse.from(result.evidence) {
                Evidence(
                    it.segmentId,
                    it.noteId,
                    it.text,
                    it.atMs,
                    result.speakers[it.segmentId]?.let(AgentSpeakerResponse::from),
                )
            },
            ProjectKnowledgePageResponse.from(result.origins, Origin::from),
        )
    }
}
