package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.dto.MeetingAnalysisResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.application.exception.rejectReasons
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import com.heymoa.common.domain.reject
import com.heymoa.common.presentation.api.validation.check
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/** 종결 callback 을 읽습니다. 영수증은 [MeetingAnalysisResponseReader] 가, 영역 결과는 결과 DTO 의 validator 규칙이 봅니다. */
@Component
class MeetingAnalysisCallbackReader(
    mapper: ObjectMapper,
    private val receipts: MeetingAnalysisResponseReader,
    private val validator: Validator,
) : MeetingRelationsResultReader,
    MeetingSummaryReader {
    private val relations = mapper.heymoaAiReader(MeetingRelationsResultRequest::class.java)
    private val evaluation = mapper.heymoaAiReader(MeetingEvaluationResultRequest::class.java)

    override fun relations(callbackBody: String): MeetingRelationsResult? {
        val node = receipts.payload(callbackBody).regions
            .singleOrNull { it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.SUCCEEDED }
            ?.result ?: return null
        return result(MeetingAnalysisRegion.RELATIONS, node) as MeetingRelationsResult
    }

    override fun overview(callbackBody: String): String? {
        val summary = receipts.payload(callbackBody).regions
            .singleOrNull { it.region == MeetingAnalysisRegion.SUMMARY && it.status == MeetingRegionStatus.SUCCEEDED }
            ?.result ?: return null
        val lines = listOfNotNull(summary.path("headline").path("text").textValue()) +
            summary.path("lead").mapNotNull { it.path("text").textValue() }
        return lines.joinToString("\n")
    }

    fun read(body: String): ReceiveMeetingAnalysisCommand {
        val payload = receipts.payload(body)
        reject(
            MeetingAnalysisRejectReason.NOT_TERMINAL to (payload.status != MeetingAnalysisStatus.TERMINAL),
            MeetingAnalysisRejectReason.RESULT_MISSING to
                payload.regions.any { it.status == MeetingRegionStatus.SUCCEEDED && it.result == null },
        ) { MeetingAnalysisResultInvalidException(it) }
        // ponytail: SUMMARY 는 모양을 보지 않고 콜백 원문으로만 보관한다. 노트 맥락(2-8)이 원문에서 꺼낸다 — 쓰는 쪽이 생기면 리더를 붙인다
        val results = payload.results().filterKeys { it != MeetingAnalysisRegion.SUMMARY }
            .mapValues { (region, result) -> result(region, result) }
        return ReceiveMeetingAnalysisCommand(payload.toReceipt(), results, body)
    }

    private fun result(
        region: MeetingAnalysisRegion,
        node: com.fasterxml.jackson.databind.JsonNode,
    ): MeetingAnalysisResult {
        val request = try {
            when (region) {
                MeetingAnalysisRegion.RELATIONS -> relations.readValue<MeetingRelationsResultRequest>(node)
                MeetingAnalysisRegion.EVALUATION -> evaluation.readValue<MeetingEvaluationResultRequest>(node)
                MeetingAnalysisRegion.SUMMARY -> error("SUMMARY 결과는 읽지 않습니다.")
            }
        } catch (_: JsonProcessingException) {
            throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
        }
        validator.check(request) { MeetingAnalysisResultInvalidException(rejectReasons(it)) }
        return when (request) {
            is MeetingRelationsResultRequest -> request.toResult()
            is MeetingEvaluationResultRequest -> request.toResult()
            else -> throw MeetingAnalysisResultInvalidException(MeetingAnalysisRejectReason.FORMAT_INVALID)
        }
    }
}
