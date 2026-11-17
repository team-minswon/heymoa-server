package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.note.domain.Agenda
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

data class MeetingAgendaSummaryResultRequest(
    @param:JsonProperty(required = true) val headline: String?,
    val decisions: List<@Valid Sentence>,
    val sections: List<@Valid Section>,
    @field:Min(0) val asOfSequence: Long? = null,
    val abstract: String? = null,
    val agendaLinks: List<@Valid MeetingPriorLinksResultRequest.AgendaLink>? = null,
) {
    /** [asOfSequence] 가 있으면 새 모양(회의 뒤 안건 확정), 없으면 옛 모양입니다. */
    @JsonIgnore
    @AssertTrue
    fun isOneShape(): Boolean {
        val settled = sections.map { it.settled }.toSet()
        return if (asOfSequence != null) false !in settled else true !in settled
    }

    @JsonIgnore
    @AssertTrue
    fun isOrdinalsDistinct() = sections.mapNotNull { it.ordinal }.let { it.distinct().size == it.size }

    fun toResult() = MeetingAgendaSummaryResult(
        headline,
        decisions.map { it.toSentence() },
        sections.map { it.toSection() },
        asOfSequence,
        abstract?.trim()?.takeIf { it.isNotEmpty() },
        agendaLinks?.map { it.toLink() },
    )

    data class Section(
        @field:Min(1) val ordinal: Int? = null,
        @field:Size(max = Agenda.MAX_CONTENT_LENGTH) val title: String,
        @field:Valid val agenda: MeetingAnalysisReferenceRequest? = null,
        val members: List<@Valid MeetingAnalysisReferenceRequest> = emptyList(),
        val description: List<@Valid Sentence>,
        val conclusions: List<@Valid Sentence>,
        val openItems: List<@Valid Sentence>,
        val agendaId: String? = null,
        @field:Size(max = 100) val ref: String? = null,
        val completed: Boolean = false,
        val proposalIds: List<String>? = null,
        /** 안건 요약. 새 모양만 싣고, 없거나 비었으면 null 로 저장합니다. */
        @field:Size(max = Agenda.MAX_CONTENT_LENGTH) val summary: String? = null,
    ) {
        @get:JsonIgnore
        val settled: Boolean get() = proposalIds != null

        @JsonIgnore
        @AssertTrue
        fun isShapeConsistent() = if (settled) {
            ordinal == null && agenda == null && members.isEmpty() && title.isNotBlank() &&
                (agendaId != null || ref != null)
        } else {
            ordinal != null && agendaId == null && ref == null
        }

        fun toSection() = MeetingAgendaSummaryResult.Section(
            ordinal,
            title,
            agenda?.toReference(),
            members.map { it.toReference() },
            description.map { it.toSentence() },
            conclusions.map { it.toSentence() },
            openItems.map { it.toSentence() },
            agendaId,
            ref,
            completed,
            proposalIds,
            summary?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    data class Sentence(val text: String, @field:NotEmpty val proposals: List<@Valid MeetingAnalysisReferenceRequest>) {
        fun toSentence() = MeetingAgendaSummaryResult.Sentence(text, proposals.map { it.toReference() })
    }
}
