package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.RelationDirection
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

/**
 * 확장 조회의 질의. **홉·한도가 필수다** — 상한 없는 탐색을 열지 않는다. 승인 판은 형제 조회처럼 선택이고, 주면 그 판이
 * 아닐 때 충돌이다. 확장은 한 번에 끝나 커서가 없으므로 판을 고정할 이유가 없다. 상한의 실제 값은 `application.yml` 이
 * 정본이라 여기서는 형식만 본다.
 */
data class ProjectKnowledgeRelationsRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    @field:Size(min = 1, message = "확장할 항목이 필요합니다.") val itemId: List<String> = emptyList(),
    val direction: RelationDirection = RelationDirection.BOTH,
    val kind: List<String> = emptyList(),
    @field:NotNull @field:Min(1) val hops: Int? = null,
    @field:NotNull @field:Min(1) val limit: Int? = null,
    val currentOnly: Boolean = true,
) {
    @AssertTrue(message = "확장할 항목이 중복됩니다.")
    fun isFrontierDistinct() = itemId.distinct().size == itemId.size

    @AssertTrue(message = "관계 종류는 비울 수 없습니다.")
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
