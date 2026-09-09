package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.meetingAnalysisReader
import com.heymoa.analysis.presentation.api.dto.MeetingAnalysisCallbackRequest
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import org.springframework.stereotype.Component

@Component
class MeetingAnalysisCallbackReader(mapper: ObjectMapper) {
    private val reader = mapper.meetingAnalysisReader(MeetingAnalysisCallbackRequest::class.java)
    private val relations = mapper.meetingAnalysisReader(MeetingRelationsResultRequest::class.java)
    private val evaluation = mapper.meetingAnalysisReader(MeetingEvaluationResultRequest::class.java)

    fun read(body: String): ReceiveMeetingAnalysisCommand = try {
        val wire = reader.readValue<MeetingAnalysisCallbackRequest>(body)
        val receipt = wire.toReceipt()
        val results = wire.regions.filter { it.status == MeetingRegionStatus.SUCCEEDED }.associate {
            val result = it.result ?: throw MeetingAnalysisResultInvalidException()
            it.region to when (it.region) {
                MeetingAnalysisRegion.RELATIONS -> relations.readValue<MeetingRelationsResultRequest>(result).toResult()

                MeetingAnalysisRegion.EVALUATION -> evaluation.readValue<MeetingEvaluationResultRequest>(
                    result,
                ).toResult()
            }
        }
        if (wire.regions.any { it.status != MeetingRegionStatus.SUCCEEDED && it.result != null }) {
            throw MeetingAnalysisResultInvalidException()
        }
        ReceiveMeetingAnalysisCommand(receipt, results, body)
    } catch (_: JsonProcessingException) {
        throw MeetingAnalysisResultInvalidException()
    }
}
