package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeRelationsQuery
import com.heymoa.project.application.dto.RelationDirection
import io.hypersistence.tsid.TSID
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size

/**
 * 확장 조회의 질의. **승인 판·홉·한도가 전부 필수다** — 형제 조회는 판이 선택이지만 여기서는 판
 * 고정이 계약이고, 상한 없는 탐색을 열지 않는다. 상한의 실제 값은 `application.yml` 이 정본이라
 * 여기서는 형식만 본다.
 */
data class ProjectKnowledgeRelationsRequest(
    @field:NotNull @field:Min(0) val approvalVersion: Long? = null,
    @field:Size(min = 1, message = "확장할 항목이 필요합니다.") val itemId: List<TSID> = emptyList(),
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
        checkNotNull(approvalVersion),
        itemId.map { it.toString() },
        direction,
        kind,
        checkNotNull(hops),
        checkNotNull(limit),
        currentOnly,
    )
}
