package com.heymoa.project.infra.ai

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.common.presentation.api.validation.check
import com.heymoa.project.application.exception.ProjectAnalysisResultInvalidException
import com.heymoa.project.application.exception.projectRejectReasons
import com.heymoa.project.domain.ProjectAnalysisExecution
import com.heymoa.project.domain.ProjectAnalysisRejectReason
import com.heymoa.project.infra.ai.dto.ProjectAnalysisReceiptPayload
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** AI 접수 응답과 보관한 callback 원문을 영수증으로 읽습니다. 형식은 Jackson 이, 규칙은 validator 가 봅니다. */
@Component
class ProjectAnalysisResponseReader(mapper: ObjectMapper, private val validator: Validator) {
    private val reader = mapper.heymoaAiReader(ProjectAnalysisReceiptPayload::class.java)

    fun read(body: String): ProjectAnalysisExecution = payload(body).execution()

    fun payload(body: String): ProjectAnalysisReceiptPayload {
        val payload = try {
            reader.readValue<ProjectAnalysisReceiptPayload>(body)
        } catch (_: JsonProcessingException) {
            throw ProjectAnalysisResultInvalidException(ProjectAnalysisRejectReason.FORMAT_INVALID)
        }
        validator.check(payload) { ProjectAnalysisResultInvalidException(projectRejectReasons(it)) }
        return payload
    }
}
