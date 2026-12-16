package com.heymoa.project.application

import com.heymoa.project.application.dto.ProjectDecisionDetail
import com.heymoa.project.application.dto.ProjectDecisionRelation
import com.heymoa.project.application.dto.ProjectDecisionResult
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.shared.domain.ProposalKind
import org.springframework.stereotype.Component

@Component
class ReadProjectDecisionsHandler(
    private val knowledge: ProjectKnowledgeQueryDao,
    private val decisions: ProjectDecisionQueryDao,
) {
    fun find(projectId: String, decisionId: String): ProjectDecisionResult {
        val item = knowledge.itemsByIds(projectId, setOf(decisionId), withEvidence = false)
            .singleOrNull { it.kind == ProposalKind.DECISION } ?: throw ProjectKnowledgeItemNotFoundException()
        return decisions.describe(projectId, listOf(item)).single()
    }

    fun detail(projectId: String, decisionId: String): ProjectDecisionDetail {
        val decision = find(projectId, decisionId)
        return ProjectDecisionDetail(
            decision,
            decisions.supersededBy(projectId, decisionId),
            relations(projectId, decisionId),
            knowledge.evidenceByIds(projectId, knowledge.evidenceIdsOfItem(projectId, decisionId), null, DETAIL_LIMIT),
        )
    }

    private fun relations(projectId: String, decisionId: String): List<ProjectDecisionRelation> {
        val relations = knowledge.relationsOfItem(projectId, decisionId, null, DETAIL_LIMIT, withEvidence = false)
        val others = knowledge.itemsByIds(
            projectId,
            relations.flatMap { listOf(it.source.itemId, it.target.itemId) }.toSet() - decisionId,
            withEvidence = false,
        ).associateBy { it.reference.itemId }
        return relations.mapNotNull { relation ->
            val outgoing = relation.source.itemId == decisionId
            val other = others[if (outgoing) relation.target.itemId else relation.source.itemId]
                ?: return@mapNotNull null
            ProjectDecisionRelation(
                relation.id,
                relation.kind,
                relation.label,
                relation.reason,
                relation.current,
                outgoing,
                other.reference.itemId,
                other.kind,
                other.content,
            )
        }
    }

    private companion object {
        const val DETAIL_LIMIT = 100
    }
}
