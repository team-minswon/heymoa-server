package com.heymoa.analysis.presentation.api

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.dto.MeetingAnalysisResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.domain.MeetingAnalysisRegion
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.analysis.infra.ai.heymoaAiReader
import com.heymoa.analysis.infra.ai.receivedAiResult
import com.heymoa.analysis.infra.ai.storedAiResult
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingSummaryResultRequest
import com.heymoa.common.domain.AiResultInvalidException
import com.heymoa.common.domain.reject
import jakarta.validation.Validator
import org.springframework.stereotype.Component

/**
 * 회의 분석 callback 을 읽습니다. 받은 callback 은 영역마다 결과 DTO 로 읽어 검사하고, 수신이 검사해 저장한 원문은 조회를 위해
 * 다시 읽기만 합니다.
 */
@Component
class MeetingAnalysisCallbackReader(
    mapper: ObjectMapper,
    private val receipts: MeetingAnalysisResponseReader,
    private val validator: Validator,
) : MeetingRelationsResultReader,
    MeetingSummaryReader {
    private val relations = mapper.heymoaAiReader(MeetingRelationsResultRequest::class.java)
    private val evaluation = mapper.heymoaAiReader(MeetingEvaluationResultRequest::class.java)
    private val summary = mapper.heymoaAiReader(MeetingSummaryResultRequest::class.java)

    override fun relations(callbackBody: String): MeetingRelationsResult? {
        val node = receipts.stored(callbackBody).regions
            .singleOrNull { it.region == MeetingAnalysisRegion.RELATIONS && it.status == MeetingRegionStatus.SUCCEEDED }
            ?.result ?: return null
        return storedAiResult { relations.readValue<MeetingRelationsResultRequest>(node) }.toResult()
    }

    override fun summary(callbackBody: String): MeetingSummaryRegion? {
        val region = receipts.stored(callbackBody).regions
            .singleOrNull { it.region == MeetingAnalysisRegion.SUMMARY } ?: return null
        val result = region.result?.let { node ->
            storedAiResult { summary.readValue<MeetingSummaryResultRequest>(node) }.toResult()
        }
        return MeetingSummaryRegion(region.status, region.resultVersion, result)
    }

    override fun overview(callbackBody: String): String? {
        val result = summary(callbackBody)?.result ?: return null
        return (listOfNotNull(result.headline?.text) + result.lead.map { it.text }).joinToString("\n")
    }

    /**
     * 영역마다 결과 DTO 로 읽은 뒤 영역 사이 규칙을 봅니다. SUMMARY 는 같은 callback 의 RELATIONS 결과 위에서만 뜻이 있어,
     * RELATIONS 가 성공해야 하고 SUMMARY 가 가리키는 관계가 그 결과에 있어야 합니다.
     */
    fun read(analysisRequestId: String, body: String): ReceiveMeetingAnalysisCommand {
        val payload = receipts.received(analysisRequestId, body)
        reject(
            MeetingAnalysisRejectReason.NOT_TERMINAL to (payload.status != MeetingAnalysisStatus.TERMINAL),
            MeetingAnalysisRejectReason.RESULT_MISSING to
                payload.regions.any { it.status == MeetingRegionStatus.SUCCEEDED && it.result == null },
        ) { AiResultInvalidException(analysisRequestId, rules = it) }
        val results = payload.results().mapValues { (region, node) -> result(analysisRequestId, region, node) }
        val relations = results[MeetingAnalysisRegion.RELATIONS] as? MeetingRelationsResult
        val summary = results[MeetingAnalysisRegion.SUMMARY] as? MeetingSummaryResult
        reject(
            MeetingAnalysisRejectReason.SUMMARY_WITHOUT_RELATIONS to (summary != null && relations == null),
            MeetingAnalysisRejectReason.SUMMARY_RELATION_UNKNOWN to
                (summary != null && relations != null && !relations.relationKeys.containsAll(summary.relationKeys)),
        ) { AiResultInvalidException(analysisRequestId, rules = it) }
        return ReceiveMeetingAnalysisCommand(payload.toReceipt(), results, body)
    }

    /** 깨진 필드 경로 앞에 영역 이름을 붙입니다. */
    private fun result(
        analysisRequestId: String,
        region: MeetingAnalysisRegion,
        node: JsonNode,
    ): MeetingAnalysisResult {
        val at = "${region.name}."
        return when (region) {
            MeetingAnalysisRegion.RELATIONS -> receivedAiResult(analysisRequestId, validator, at) {
                relations.readValue<MeetingRelationsResultRequest>(node)
            }.toResult()

            MeetingAnalysisRegion.EVALUATION -> receivedAiResult(analysisRequestId, validator, at) {
                evaluation.readValue<MeetingEvaluationResultRequest>(node)
            }.toResult()

            MeetingAnalysisRegion.SUMMARY -> receivedAiResult(analysisRequestId, validator, at) {
                summary.readValue<MeetingSummaryResultRequest>(node)
            }.toResult()
        }
    }
}
