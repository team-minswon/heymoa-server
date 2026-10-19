package com.heymoa.agentcontext.presentation.api.dto

import com.heymoa.agentcontext.application.dto.AgentKnowledgeQuery
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.ProposalKind
import org.springframework.format.annotation.DateTimeFormat
import java.time.LocalDate

data class AgentKnowledgeQueryRequest(
    val itemIds: List<String> = emptyList(),
    val direction: RelationDirection = RelationDirection.BOTH,
    val kinds: List<String> = emptyList(),
    val hops: Int = 1,
    val limit: Int? = null,
    val currentOnly: Boolean = true,
    val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val targetItemIds: Set<String> = emptySet(),
    val targetKind: ProposalKind? = null,
    val targetStatus: KnowledgeTaskStatus? = null,
    val targetAssignee: String? = null,
    @field:DateTimeFormat(iso = DateTimeFormat.ISO.DATE) val targetDueBefore: LocalDate? = null,
    val targetDueMissing: Boolean = false,
    val targetOverdue: Boolean = false,
    val stopOnTarget: Boolean = true,
) {
    fun toQuery(): AgentKnowledgeQuery {
        val hasTaskFilter =
            targetStatus != null || targetAssignee != null || targetDueBefore != null || targetDueMissing ||
                targetOverdue
        val filter = if (hasTaskFilter) {
            AgentTaskFilterRequest(
                status = targetStatus,
                assignee = targetAssignee,
                dueBefore = targetDueBefore,
                dueMissing = targetDueMissing,
                overdue = targetOverdue,
            ).toQuery()
        } else {
            null
        }
        return AgentKnowledgeQuery(
            itemIds, direction, kinds, hops, limit, currentOnly, approvalVersion, afterRelationId,
            targetItemIds, targetKind, filter, stopOnTarget,
        )
    }
}
