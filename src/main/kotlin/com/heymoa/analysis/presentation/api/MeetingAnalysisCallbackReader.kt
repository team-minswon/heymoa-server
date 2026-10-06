package com.heymoa.analysis.presentation.api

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
import com.heymoa.analysis.infra.ai.dto.MeetingAnalysisReceiptPayload
import com.heymoa.analysis.presentation.api.dto.MeetingAgendaSummaryResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingItemEnrichmentResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingPriorLinksResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingSummaryResultRequest
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.application.reject
import com.heymoa.common.infra.ai.heymoaAiReader
import com.heymoa.common.infra.ai.receivedAiResult
import com.heymoa.common.infra.ai.storedAiResult
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/**
 * 회의 분석 callback 을 읽습니다. 받은 callback 은 영역마다 결과 DTO 로 읽어 검사하고, 수신이 검사해 저장한 원문은 조회를 위해
 * 다시 읽기만 합니다.
 */
@Component
class MeetingAnalysisCallbackReader(
    mapper: JsonMapper,
    private val receipts: MeetingAnalysisResponseReader,
    private val validator: Validator,
) : MeetingRelationsResultReader,
    MeetingSummaryReader {
    private val relations = mapper.heymoaAiReader(MeetingRelationsResultRequest::class.java)
    private val evaluation = mapper.heymoaAiReader(MeetingEvaluationResultRequest::class.java)
    private val summary = mapper.heymoaAiReader(MeetingSummaryResultRequest::class.java)
    private val agendaSummary = mapper.heymoaAiReader(MeetingAgendaSummaryResultRequest::class.java)
    private val priorLinks = mapper.heymoaAiReader(MeetingPriorLinksResultRequest::class.java)
    private val itemEnrichment = mapper.heymoaAiReader(MeetingItemEnrichmentResultRequest::class.java)

    override fun relations(callbackBody: String): MeetingRelationsResult? {
        val payload = receipts.stored(callbackBody)
        return relationsOf(payload.schemaVersion, payload.regions)
    }

    /** 원문을 한 번 읽어 SUMMARY 가 성공했으면 조립에 쓸 같은 callback 의 RELATIONS 결과도 함께 담습니다. */
    override fun summary(callbackBody: String): MeetingSummaryRegion? {
        val regions = receipts.stored(callbackBody).regions
        val region = regions.singleOrNull { it.region == MeetingAnalysisRegion.SUMMARY } ?: return null
        val result = region.result?.let(::summaryOf)
        return MeetingSummaryRegion(
            region.status,
            region.resultVersion,
            result,
            result?.let {
                relationsOf(null, regions)
            },
        )
    }

    override fun overview(callbackBody: String): String? {
        val payload = receipts.stored(callbackBody)
        val node = succeeded(payload.regions, MeetingAnalysisRegion.SUMMARY) ?: return null
        if (payload.schemaVersion != null) {
            val result = storedAiResult { agendaSummary.readValue<MeetingAgendaSummaryResultRequest>(node) }.toResult()
            return (listOfNotNull(result.headline) + result.decisions.map { it.text }).joinToString("\n")
        }
        val result = summaryOf(node)
        return (listOfNotNull(result.headline?.text) + result.lead.map { it.text }).joinToString("\n")
    }

    private fun relationsOf(schemaVersion: Int?, regions: List<MeetingAnalysisReceiptPayload.Region>) =
        succeeded(regions, MeetingAnalysisRegion.RELATIONS)?.let { node ->
            if (schemaVersion == null) {
                storedAiResult { relations.readValue<MeetingRelationsResultRequest>(node) }.toResult()
            } else {
                storedAiResult { priorLinks.readValue<MeetingPriorLinksResultRequest>(node) }.toResult()
            }
        }

    private fun summaryOf(node: JsonNode): MeetingSummaryResult =
        storedAiResult { summary.readValue<MeetingSummaryResultRequest>(node) }.toResult()

    private fun succeeded(regions: List<MeetingAnalysisReceiptPayload.Region>, region: MeetingAnalysisRegion) =
        regions.singleOrNull { it.region == region && it.status == MeetingRegionStatus.SUCCEEDED }?.result

    /**
     * 영역마다 결과 DTO 로 읽은 뒤 영역 사이 규칙을 봅니다. SUMMARY 는 같은 callback 의 RELATIONS 결과 위에서만 뜻이 있어,
     * RELATIONS 가 성공해야 하고 SUMMARY 가 가리키는 관계가 그 결과에 있어야 합니다.
     */
    fun read(analysisRequestId: String, body: String): ReceiveMeetingAnalysisCommand {
        val payload = receipts.received(analysisRequestId, body)
        reject(
            MeetingAnalysisRejectReason.NOT_TERMINAL to (
                payload.status == MeetingAnalysisStatus.ACCEPTED ||
                    (payload.status == MeetingAnalysisStatus.RUNNING && payload.schemaVersion == null)
                ),
            MeetingAnalysisRejectReason.RESULT_MISSING to
                payload.regions.any { it.status == MeetingRegionStatus.SUCCEEDED && it.result == null },
        ) { AiResultInvalidException(analysisRequestId, rules = it) }
        val results = payload.results().mapValues { (region, node) ->
            result(analysisRequestId, payload.schemaVersion, region, node)
        }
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
        schemaVersion: Int?,
        region: MeetingAnalysisRegion,
        node: JsonNode,
    ): MeetingAnalysisResult {
        val at = "${region.name}."
        val legacy = schemaVersion == null
        return when (region) {
            MeetingAnalysisRegion.RELATIONS -> if (legacy) {
                receivedAiResult(analysisRequestId, validator, at) {
                    relations.readValue<MeetingRelationsResultRequest>(node)
                }.toResult()
            } else {
                receivedAiResult(analysisRequestId, validator, at) {
                    priorLinks.readValue<MeetingPriorLinksResultRequest>(node)
                }.toResult()
            }

            MeetingAnalysisRegion.EVALUATION -> receivedAiResult(analysisRequestId, validator, at) {
                evaluation.readValue<MeetingEvaluationResultRequest>(node)
            }.toResult()

            MeetingAnalysisRegion.SUMMARY -> if (legacy) {
                receivedAiResult(analysisRequestId, validator, at) {
                    summary.readValue<MeetingSummaryResultRequest>(node)
                }.toResult()
            } else {
                receivedAiResult(analysisRequestId, validator, at) {
                    agendaSummary.readValue<MeetingAgendaSummaryResultRequest>(node)
                }.toResult()
            }

            MeetingAnalysisRegion.ITEM_ENRICHMENT -> receivedAiResult(analysisRequestId, validator, at) {
                itemEnrichment.readValue<MeetingItemEnrichmentResultRequest>(node)
            }.toResult()
        }
    }
}
