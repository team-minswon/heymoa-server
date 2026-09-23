package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeDetailQuery
import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.proposal.domain.ProposalKind
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

data class ProjectKnowledgeListRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    val afterItemId: String? = null,
    @field:Min(1) @field:Max(100) val limit: Int = 50,
    val currentOnly: Boolean = true,
    val kind: ProposalKind? = null,
) {
    /** 커서는 같은 승인 판 안에서만 뜻이 있다. */
    @AssertTrue(message = "커서로 이어 읽으려면 승인 판이 필요합니다.")
    fun isCursorVersioned() = afterItemId == null || approvalVersion != null

    fun toQuery() = ProjectKnowledgeListQuery(approvalVersion, afterItemId, limit, currentOnly, kind)
}

data class ProjectKnowledgeDetailRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    val afterRelationId: String? = null,
    val afterEvidenceId: String? = null,
    @field:Min(0) @field:Max(100) val relationLimit: Int = 50,
    @field:Min(0) @field:Max(100) val evidenceLimit: Int = 50,
) {
    /** 커서는 같은 승인 판 안에서, 그리고 그 목록을 실제로 읽을 때만 뜻이 있다. */
    @AssertTrue(message = "관계 커서로 이어 읽으려면 승인 판과 0 보다 큰 관계 한도가 필요합니다.")
    fun isRelationCursorReadable() = afterRelationId == null || (approvalVersion != null && relationLimit > 0)

    @AssertTrue(message = "근거 커서로 이어 읽으려면 승인 판과 0 보다 큰 근거 한도가 필요합니다.")
    fun isEvidenceCursorReadable() = afterEvidenceId == null || (approvalVersion != null && evidenceLimit > 0)

    fun toQuery() = ProjectKnowledgeDetailQuery(
        approvalVersion,
        afterRelationId,
        afterEvidenceId,
        relationLimit,
        evidenceLimit,
    )
}
