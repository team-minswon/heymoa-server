package com.heymoa.project.infra.ai

import com.heymoa.common.infra.ai.heymoaAiReader
import com.heymoa.common.infra.ai.receivedAiResult
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** AI callback 을 영수증으로 읽고 검사합니다. 형식은 Jackson 이, 규칙은 validator 가 봅니다. */
@Component
class ProjectAnalysisResponseReader(mapper: JsonMapper, private val validator: Validator) {
    private val reader = mapper.heymoaAiReader(ProjectAnalysisReceiptPayload::class.java)

    fun payload(analysisRequestId: String, body: String): ProjectAnalysisReceiptPayload =
        receivedAiResult(analysisRequestId, validator) { reader.readValue<ProjectAnalysisReceiptPayload>(body) }
}
