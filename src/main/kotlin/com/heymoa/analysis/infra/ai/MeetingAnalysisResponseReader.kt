package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.dto.MeetingAnalysisReceipt
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.application.exception.rejectReasons
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.infra.ai.dto.MeetingAnalysisReceiptPayload
import com.heymoa.common.presentation.api.validation.check
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** AI 접수 응답과 보관한 callback 원문을 영수증으로 읽습니다. 형식은 Jackson 이, 규칙은 validator 가 봅니다. */
@Component
class MeetingAnalysisResponseReader(mapper: ObjectMapper, private val validator: Validator) {
    private val reader = mapper.meetingAnalysisReader(MeetingAnalysisReceiptPayload::class.java)

    fun read(body: String): MeetingAnalysisReceipt = payload(body).toReceipt()
    fun readStored(body: String): MeetingAnalysisReceipt = read(body)

    fun payload(body: String): MeetingAnalysisReceiptPayload {
        val payload = try {
            reader.readValue<MeetingAnalysisReceiptPayload>(body)
        } catch (_: JsonProcessingException) {
            throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
        }
        validator.check(payload) { MeetingAnalysisResultInvalidException(rejectReasons(it)) }
        return payload
    }
}
