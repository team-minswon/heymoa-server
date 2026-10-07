package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.application.MeetingAnalysisResponseReadPort
import com.heymoa.analysis.application.dto.MeetingAnalysisReceiptPayload
import com.heymoa.common.infra.ai.heymoaAiReader
import com.heymoa.common.infra.ai.receivedAiResult
import com.heymoa.common.infra.ai.storedAiResult
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/** callback 을 영수증으로 읽습니다. 받은 원문은 검사하고, 수신이 검사해 저장한 원문은 다시 검사하지 않습니다. */
@Component
class MeetingAnalysisResponseReader(mapper: JsonMapper, private val validator: Validator) :
    MeetingAnalysisResponseReadPort {
    private val reader = mapper.heymoaAiReader(MeetingAnalysisReceiptPayload::class.java)

    override fun received(analysisRequestId: String, body: String): MeetingAnalysisReceiptPayload =
        receivedAiResult(analysisRequestId, validator) { reader.readValue<MeetingAnalysisReceiptPayload>(body) }

    override fun stored(callbackBody: String): MeetingAnalysisReceiptPayload =
        storedAiResult { reader.readValue<MeetingAnalysisReceiptPayload>(callbackBody) }
}
