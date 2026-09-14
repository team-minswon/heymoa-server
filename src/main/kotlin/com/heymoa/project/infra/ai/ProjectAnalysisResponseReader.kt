package com.heymoa.project.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.analysis.infra.ai.receivedAiResult
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** AI 접수 응답과 callback 을 영수증으로 읽고 검사합니다. 형식은 Jackson 이, 규칙은 validator 가 봅니다. */
@Component
class ProjectAnalysisResponseReader(mapper: ObjectMapper, private val validator: Validator) {
    private val reader = mapper.heymoaAiReader(ProjectAnalysisReceiptPayload::class.java)

    fun read(analysisRequestId: String, body: String): ProjectAnalysisExecution =
        payload(analysisRequestId, body).execution()

    fun payload(analysisRequestId: String, body: String): ProjectAnalysisReceiptPayload =
        receivedAiResult(analysisRequestId, validator) { reader.readValue<ProjectAnalysisReceiptPayload>(body) }
}
