package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisReceipt
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import org.springframework.stereotype.Component

/** AI 접수 응답과 보관한 callback 원문을 영수증으로 읽습니다. 두 경로의 형식이 같아 reader 도 하나입니다. */
@Component
class MeetingAnalysisResponseReader(mapper: ObjectMapper) {
    private val reader = mapper.meetingAnalysisReader(MeetingAnalysisReceiptPayload::class.java)

    fun read(body: String): MeetingAnalysisReceipt = payload(body).toReceipt()
    fun readStored(body: String): MeetingAnalysisReceipt = read(body)

    fun payload(body: String): MeetingAnalysisReceiptPayload = try {
        reader.readValue<MeetingAnalysisReceiptPayload>(body)
    } catch (_: JsonProcessingException) {
        throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
    }
}
