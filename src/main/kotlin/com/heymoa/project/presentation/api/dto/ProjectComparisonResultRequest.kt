package com.heymoa.project.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.project.application.dto.ProjectComparisonClaims
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.presentation.api.dto.ProjectComparisonReferenceType.APPROVED
import com.heymoa.project.presentation.api.dto.ProjectComparisonReferenceType.REVIEW

data class ProjectComparisonResultRequest(
    val relations: List<Relation>,
    val updates: List<ProjectApprovalUpdateRequest>,
    val additions: List<ProjectApprovalAdditionRequest>,
    val limitations: List<String>,
    val unresolved: List<Unresolved>,
) {
    fun claims(): ProjectComparisonClaims {
        if (limitations.any { it.isBlank() } || updates.map { it.target }.distinct().size != updates.size ||
            additions.map { it.source.item }.distinct().size != additions.size
        ) {
            throw ProjectAnalysisResultInvalidException()
        }
        return ProjectComparisonClaims(
            relations.map { it.source.claim(REVIEW, it.citations) } +
                updates.flatMap { it.support }.map { it.claim() } + additions.map { it.source.claim() } +
                unresolved.map { it.item.claim(REVIEW) },
            relations.map {
                it.target.claim(APPROVED, it.approvedEvidence)
            } + updates.map { it.target.claim(APPROVED) },
        )
    }

    data class Relation(
        val source: ProjectComparisonReferenceRequest,
        val target: ProjectComparisonReferenceRequest,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val judgment: ProjectRelationJudgment,
        val reason: String,
        @param:JsonProperty(required = true) val conditions: String?,
        val citations: List<String>,
        val approvedEvidence: List<String>,
    ) {
        init {
            if (kind.isBlank() || label.isBlank() || definitionVersion <= 0 || reason.isBlank() ||
                conditions?.isBlank() == true
            ) {
                throw ProjectAnalysisResultInvalidException()
            }
        }
    }

    data class Unresolved(val item: ProjectComparisonReferenceRequest, val reason: String) {
        init {
            if (reason.isBlank()) throw ProjectAnalysisResultInvalidException()
        }
    }
}
