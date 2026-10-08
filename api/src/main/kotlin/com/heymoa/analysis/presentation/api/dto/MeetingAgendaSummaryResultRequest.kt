package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotEmpty

/**
 * 판 2 SUMMARY 결과입니다. 글과 개수에 품질 규칙은 두지 않고, 섹션 번호가 겹치지 않는지만 봅니다. 화면이 주제를 번호로 가리킵니다.
 */
data class MeetingAgendaSummaryResultRequest(
    @param:JsonProperty(required = true) val headline: String?,
    val decisions: List<@Valid Sentence>,
    val sections: List<@Valid Section>,
) {
    @JsonIgnore
    @AssertTrue
    fun isOrdinalsDistinct() = sections.map { it.ordinal }.distinct().size == sections.size

    fun toResult() = MeetingAgendaSummaryResult(
        headline,
        decisions.map { it.toSentence() },
        sections.map { it.toSection() },
    )

    data class Section(
        @field:Min(1) val ordinal: Int,
        val title: String,
        @param:JsonProperty(required = true) @field:Valid val agenda: MeetingAnalysisReferenceRequest?,
        val members: List<@Valid MeetingAnalysisReferenceRequest>,
        val description: List<@Valid Sentence>,
        val conclusions: List<@Valid Sentence>,
        val openItems: List<@Valid Sentence>,
    ) {
        fun toSection() = MeetingAgendaSummaryResult.Section(
            ordinal,
            title,
            agenda?.toReference(),
            members.map { it.toReference() },
            description.map { it.toSentence() },
            conclusions.map { it.toSentence() },
            openItems.map { it.toSentence() },
        )
    }

    data class Sentence(val text: String, @field:NotEmpty val proposals: List<@Valid MeetingAnalysisReferenceRequest>) {
        fun toSentence() = MeetingAgendaSummaryResult.Sentence(text, proposals.map { it.toReference() })
    }
}
