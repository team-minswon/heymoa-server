package com.heymoa.analysis.infra.ai

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.infra.ai.dto.MeetingAnalysisReceiptPayload
import com.heymoa.common.infra.ai.heymoaAiReader
import com.heymoa.common.infra.ai.receivedAiResult
import com.heymoa.common.infra.ai.storedAiResult
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** AI 접수 응답과 callback 을 영수증으로 읽습니다. 받은 원문은 검사하고, 수신이 검사해 저장한 원문은 다시 검사하지 않습니다. */
@Component
class MeetingAnalysisResponseReader(mapper: ObjectMapper, private val validator: Validator) {
    private val reader = mapper.heymoaAiReader(MeetingAnalysisReceiptPayload::class.java)

    fun received(analysisRequestId: String, body: String): MeetingAnalysisReceiptPayload =
        receivedAiResult(analysisRequestId, validator) { reader.readValue<MeetingAnalysisReceiptPayload>(body) }

    fun stored(callbackBody: String): MeetingAnalysisReceiptPayload =
        storedAiResult { reader.readValue<MeetingAnalysisReceiptPayload>(callbackBody) }
}
