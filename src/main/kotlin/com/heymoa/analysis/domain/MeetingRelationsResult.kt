package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import com.heymoa.common.domain.reject

data class MeetingRelationsResult(val contexts: List<Context>, val relations: List<Relation>) : MeetingAnalysisResult {
    override val references get() = (
        contexts.map {
            it.proposal
        } + relations.flatMap { listOf(it.source, it.target) }
        ).toSet()
    override val citations get() = (contexts.flatMap { it.citations } + relations.flatMap { it.citations }).toSet()

    data class Context(
        val proposal: MeetingAnalysisReference,
        val explanation: String,
        val citations: List<String>,
        val judgment: MeetingRelationJudgment,
    ) {
        init {
            reject(
                "설명 공백" to explanation.isBlank(),
                *citationRules(citations, judgment).toTypedArray(),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }

    data class Relation(
        val source: MeetingAnalysisReference,
        val target: MeetingAnalysisReference,
        val kind: String,
        val label: String,
        val definitionVersion: Long,
        val reason: String,
        val judgment: MeetingRelationJudgment,
        val citations: List<String>,
    ) {
        init {
            reject(
                "자기 참조 관계" to (source.id == target.id),
                "끝점 종류 불일치" to (source.type != target.type),
                "관계 종류 공백" to kind.isBlank(),
                "표시 이름 공백" to label.isBlank(),
                "정의 버전" to (definitionVersion <= 0),
                "이유 공백" to reason.isBlank(),
                *citationRules(citations, judgment).toTypedArray(),
            ) { MeetingAnalysisResultInvalidException(it) }
        }
    }
}
