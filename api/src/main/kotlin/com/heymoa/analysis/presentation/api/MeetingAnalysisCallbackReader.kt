package com.heymoa.analysis.presentation.api

import com.heymoa.analysis.application.MeetingAnalysisResponseReadPort
import com.heymoa.analysis.application.MeetingRelationsResultReader
import com.heymoa.analysis.application.MeetingSummaryReader
import com.heymoa.analysis.application.dto.MeetingAnalysisReceiptPayload
import com.heymoa.analysis.application.dto.MeetingAnalysisResult
import com.heymoa.analysis.application.dto.MeetingItemEnrichmentResult
import com.heymoa.analysis.application.dto.MeetingRelationsResult
import com.heymoa.analysis.application.dto.MeetingSummaryRegion
import com.heymoa.analysis.application.dto.MeetingSummaryResult
import com.heymoa.analysis.application.dto.MeetingTopicRelation
import com.heymoa.analysis.application.dto.ReceiveMeetingAnalysisCommand
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.presentation.api.dto.MeetingAgendaSummaryResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingEvaluationResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingItemEnrichmentResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingPriorLinksResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingRelationsResultRequest
import com.heymoa.analysis.presentation.api.dto.MeetingSummaryResultRequest
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.application.reject
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.infra.ai.heymoaAiReader
import com.heymoa.shared.infra.ai.receivedAiResult
import com.heymoa.shared.infra.ai.storedAiResult
import jakarta.validation.Validator
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

@Component
class MeetingAnalysisCallbackReader(
    mapper: JsonMapper,
    private val receipts: MeetingAnalysisResponseReadPort,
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

    override fun enrichment(callbackBody: String): MeetingItemEnrichmentResult? =
        succeeded(receipts.stored(callbackBody).regions, MeetingAnalysisRegion.ITEM_ENRICHMENT)?.let { node ->
            storedAiResult { itemEnrichment.readValue<MeetingItemEnrichmentResultRequest>(node) }.toResult()
        }

    override fun summary(callbackBody: String): MeetingSummaryRegion? {
        val payload = receipts.stored(callbackBody)
        val region = payload.regions.singleOrNull { it.region == MeetingAnalysisRegion.SUMMARY } ?: return null
        val node = region.result
        if (payload.schemaVersion != null) {
            val agenda = node?.let {
                storedAiResult { agendaSummary.readValue<MeetingAgendaSummaryResultRequest>(it) }.toResult()
            }
            return MeetingSummaryRegion(region.status, region.resultVersion, agenda, null, emptyList())
        }
        val legacy = node?.let(::summaryOf)
        val relations = legacy?.let { relationsOf(null, payload.regions)?.relations }.orEmpty().map {
            MeetingTopicRelation(it.source.proposalId, it.target.proposalId, it.kind, it.label)
        }
        return MeetingSummaryRegion(region.status, region.resultVersion, null, legacy, relations)
    }

    override fun overview(callbackBody: String): String? {
        val payload = receipts.stored(callbackBody)
        val node = succeeded(payload.regions, MeetingAnalysisRegion.SUMMARY) ?: return null
        if (payload.schemaVersion != null) {
            val result = storedAiResult { agendaSummary.readValue<MeetingAgendaSummaryResultRequest>(node) }.toResult()
            return result.abstract
                ?: (listOfNotNull(result.headline) + result.decisions.map { it.text }).joinToString("\n")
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
        return ReceiveMeetingAnalysisCommand(payload.toReceipt(), results, body)
    }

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
