package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingAnalysisResultInvalidException
import io.hypersistence.tsid.TSID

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
            if (explanation.isBlank() || citations.distinct().size != citations.size ||
                citations.any { !TSID.isValid(it) } ||
                (judgment == MeetingRelationJudgment.PROPOSED && citations.isEmpty())
            ) {
                throw MeetingAnalysisResultInvalidException()
            }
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
            if (source.id == target.id || source.type != target.type || kind.isBlank() || label.isBlank() ||
                definitionVersion <= 0 || reason.isBlank() || citations.distinct().size != citations.size ||
                citations.any { !TSID.isValid(it) } ||
                (judgment == MeetingRelationJudgment.PROPOSED && citations.isEmpty())
            ) {
                throw MeetingAnalysisResultInvalidException()
            }
        }
    }
}
