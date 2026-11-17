package com.heymoa.analysis.infra.ai

import com.heymoa.analysis.application.MeetingAnalysisResponseReadPort
import com.heymoa.analysis.application.dto.MeetingAnalysisReceiptPayload
import com.heymoa.shared.infra.ai.heymoaAiReader
import com.heymoa.shared.infra.ai.receivedAiResult
import com.heymoa.shared.infra.ai.storedAiResult
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

@Component
class MeetingAnalysisResponseReader(mapper: JsonMapper, private val validator: Validator) :
    MeetingAnalysisResponseReadPort {
    private val reader = mapper.heymoaAiReader(MeetingAnalysisReceiptPayload::class.java)

    override fun received(analysisRequestId: String, body: String): MeetingAnalysisReceiptPayload =
        receivedAiResult(analysisRequestId, validator) { reader.readValue<MeetingAnalysisReceiptPayload>(body) }

    override fun stored(callbackBody: String): MeetingAnalysisReceiptPayload =
        storedAiResult { reader.readValue<MeetingAnalysisReceiptPayload>(callbackBody) }
}
