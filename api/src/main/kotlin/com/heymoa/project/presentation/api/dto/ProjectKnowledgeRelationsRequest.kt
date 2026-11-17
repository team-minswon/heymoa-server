package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.RelationDirection
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

data class ProjectKnowledgeRelationsRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    @field:Size(min = 1, message = "{heymoa.knowledge.expandEmpty}") val itemId: List<String> = emptyList(),
    val direction: RelationDirection = RelationDirection.BOTH,
    val kind: List<String> = emptyList(),
    @field:NotNull @field:Min(1) val hops: Int? = null,
    @field:NotNull @field:Min(1) val limit: Int? = null,
    val currentOnly: Boolean = true,
) {
    @AssertTrue(message = "{heymoa.knowledge.expandDuplicate}")
    fun isFrontierDistinct() = itemId.distinct().size == itemId.size

    @AssertTrue(message = "{heymoa.knowledge.relationTypeBlank}")
    fun isKindPresent() = kind.none { it.isBlank() }

    fun toQuery() = ProjectKnowledgeRelationsQuery(
        approvalVersion,
        itemId,
        direction,
        kind,
        checkNotNull(hops),
        checkNotNull(limit),
        currentOnly,
    )
}
