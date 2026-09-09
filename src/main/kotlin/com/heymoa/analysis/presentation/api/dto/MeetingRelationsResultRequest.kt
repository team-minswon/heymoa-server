package com.heymoa.analysis.presentation.api.dto

import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingRelationsResult

data class MeetingRelationsResultRequest(val contexts: List<Context>, val relations: List<Relation>) {
    fun toResult() = MeetingRelationsResult(contexts.map { it.toContext() }, relations.map { it.toRelation() })

    data class Context(
        val proposal: MeetingAnalysisReferenceRequest,
        val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    ) {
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
