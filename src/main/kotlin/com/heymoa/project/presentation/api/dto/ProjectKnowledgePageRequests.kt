package com.heymoa.project.presentation.api.dto

import com.heymoa.project.application.dto.ProjectKnowledgeDetailQuery
import com.heymoa.project.application.dto.ProjectKnowledgeListQuery
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import io.hypersistence.tsid.TSID
import jakarta.validation.constraints.Max
import jakarta.validation.constraints.Min

data class ProjectKnowledgeListRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    val afterItemId: TSID? = null,
    @field:Min(1) @field:Max(100) val limit: Int = 50,
    val currentOnly: Boolean = true,
) {
    fun toQuery(): ProjectKnowledgeListQuery {
        if (afterItemId != null && approvalVersion == null) throw ProjectKnowledgePageInvalidException()
        return ProjectKnowledgeListQuery(approvalVersion, afterItemId?.toString(), limit, currentOnly)
    }
}

data class ProjectKnowledgeDetailRequest(
    @field:Min(0) val approvalVersion: Long? = null,
    val afterRelationId: TSID? = null,
    val afterEvidenceId: TSID? = null,
    @field:Min(0) @field:Max(100) val relationLimit: Int = 50,
    @field:Min(0) @field:Max(100) val evidenceLimit: Int = 50,
) {
    fun toQuery(): ProjectKnowledgeDetailQuery {
        if ((afterRelationId != null && (approvalVersion == null || relationLimit == 0)) ||
            (afterEvidenceId != null && (approvalVersion == null || evidenceLimit == 0))
        ) {
            throw ProjectKnowledgePageInvalidException()
        }
        return ProjectKnowledgeDetailQuery(
            approvalVersion,
            afterRelationId?.toString(),
            afterEvidenceId?.toString(),
            relationLimit,
            evidenceLimit,
        )
    }
}
