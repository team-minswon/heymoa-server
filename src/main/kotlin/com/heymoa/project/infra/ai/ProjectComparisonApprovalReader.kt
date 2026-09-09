package com.heymoa.project.infra.ai

import com.heymoa.project.application.dto.ProjectComparisonApprovalResult
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.domain.ProjectAnalysisOutcome
import org.springframework.stereotype.Component

/** 보관한 비교 callback 원문에서 승인 근거가 될 성공 실행을 읽습니다. 보관 원문이 영수증 규칙을 못 지키면 복구 불가입니다. */
@Component
class ProjectComparisonApprovalReader(private val receipts: ProjectAnalysisResponseReader) {
    fun read(body: String): ProjectComparisonApprovalResult? {
        val payload = try {
            receipts.payload(body)
        } catch (_: ProjectAnalysisResultInvalidException) {
            throw ProjectKnowledgeUnavailableException()
        }
        return when (payload.outcome) {
            ProjectAnalysisOutcome.SUCCEEDED ->
                ProjectComparisonApprovalResult(
                    payload.runId,
                    payload.inputVersion,
                    requireNotNull(payload.resultVersion),
                )

            else -> null
        }
    }
}
