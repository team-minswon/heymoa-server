package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.analysis.infra.ai.meetingAnalysisReader
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import com.heymoa.common.domain.reject
import org.springframework.stereotype.Component

/** 종결 callback 을 읽습니다. 영수증 형식은 [MeetingAnalysisResponseReader] 가, 영역 결과 형식은 결과 DTO 가 검사합니다. */
@Component
class MeetingAnalysisCallbackReader(mapper: ObjectMapper, private val receipts: MeetingAnalysisResponseReader) {
    private val relations = mapper.meetingAnalysisReader(MeetingRelationsResultRequest::class.java)
    private val evaluation = mapper.meetingAnalysisReader(MeetingEvaluationResultRequest::class.java)

    fun read(body: String): ReceiveMeetingAnalysisCommand {
        val payload = receipts.payload(body)
        reject(
            MeetingAnalysisRejectReason.NOT_TERMINAL to (payload.status != MeetingAnalysisStatus.TERMINAL),
            MeetingAnalysisRejectReason.RESULT_MISSING to
                payload.regions.any { it.status == MeetingRegionStatus.SUCCEEDED && it.result == null },
        ) { MeetingAnalysisResultInvalidException(it) }
        val results = try {
            payload.results().mapValues { (region, result) ->
                when (region) {
                    MeetingAnalysisRegion.RELATIONS -> relations.readValue<MeetingRelationsResultRequest>(
                        result,
                    ).toResult()

                    MeetingAnalysisRegion.EVALUATION -> evaluation.readValue<MeetingEvaluationResultRequest>(
                        result,
                    ).toResult()
                }
            }
        } catch (_: JsonProcessingException) {
            throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
        }
        return ReceiveMeetingAnalysisCommand(payload.toReceipt(), results, body)
    }
}
