package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.analysis.domain.MeetingAnalysisRejectReason
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingRelationsResult
import com.heymoa.common.domain.reject

data class MeetingRelationsResultRequest(val contexts: List<Context>, val relations: List<Relation>) {
    fun toResult() = MeetingRelationsResult(contexts.map { it.toContext() }, relations.map { it.toRelation() })

    data class Context(
        val proposal: MeetingAnalysisReferenceRequest,
        val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    ) {
        init {
            reject(
                MeetingAnalysisRejectReason.EXPLANATION_BLANK to explanation.isBlank(),
                *citationRules(citations, judgment),
            ) { MeetingAnalysisResultInvalidException(it) }
        }

        fun toContext() = MeetingRelationsResult.Context(proposal.toReference(), explanation, citations, judgment)
    }

    data class Relation(
        val source: MeetingAnalysisReferenceRequest,
        val target: MeetingAnalysisReferenceRequest,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String,
        val judgment: MeetingRelationJudgment,
        val citations: List<String>,
    ) {
        init {
            val from = source.toReference()
            val to = target.toReference()
            reject(
                MeetingAnalysisRejectReason.SELF_RELATION to (from.id == to.id),
                MeetingAnalysisRejectReason.ENDPOINT_TYPE_MISMATCH to (from.type != to.type),
                MeetingAnalysisRejectReason.KIND_BLANK to kind.isBlank(),
                MeetingAnalysisRejectReason.LABEL_BLANK to label.isBlank(),
                MeetingAnalysisRejectReason.DEFINITION_VERSION_INVALID to (definitionVersion <= 0),
                MeetingAnalysisRejectReason.REASON_BLANK to reason.isBlank(),
                *citationRules(citations, judgment),
            ) { MeetingAnalysisResultInvalidException(it) }
        }

        fun toRelation() = MeetingRelationsResult.Relation(
            source.toReference(),
            target.toReference(),
            kind,
            label,
            definitionVersion,
            reason,
            judgment,
            citations,
        )
    }
}
