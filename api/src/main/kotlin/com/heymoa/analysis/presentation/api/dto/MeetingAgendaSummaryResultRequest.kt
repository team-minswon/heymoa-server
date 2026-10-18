package com.heymoa.analysis.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.fasterxml.jackson.annotation.JsonProperty
import com.heymoa.analysis.application.dto.MeetingAgendaSummaryResult
import com.heymoa.note.domain.NoteAgenda
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotEmpty
import jakarta.validation.constraints.Size

/**
 * 판 2 SUMMARY 결과입니다. 글과 개수에 품질 규칙은 두지 않고, 섹션 모양만 봅니다.
 *
 * 섹션은 두 모양 중 하나로 모두 같아야 합니다. 옛 모양은 겹치지 않는 순서 번호·AGENDA 명제·소속 참조, 새 모양(APP-1054
 * 회의 뒤 안건 확정)은 agendaId 나 ref·완료·소속 명제 id 이고 결과에 [asOfSequence] 를 싣습니다. 옛 모양은 server ② 까지 받습니다.
 */
data class MeetingAgendaSummaryResultRequest(
    @param:JsonProperty(required = true) val headline: String?,
    val decisions: List<@Valid Sentence>,
    val sections: List<@Valid Section>,
    @field:Min(0) val asOfSequence: Long? = null,
    val abstract: String? = null,
    val agendaLinks: List<@Valid MeetingPriorLinksResultRequest.AgendaLink>? = null,
) {
    /** [asOfSequence] 가 있으면 새 모양, 없으면 옛 모양입니다. 안건 없이 끝난 회의(빈 섹션)도 새 모양으로 받습니다. */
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
        @field:Size(max = NoteAgenda.MAX_CONTENT_LENGTH) val title: String,
        @field:Valid val agenda: MeetingAnalysisReferenceRequest? = null,
        val members: List<@Valid MeetingAnalysisReferenceRequest> = emptyList(),
        val description: List<@Valid Sentence>,
        val conclusions: List<@Valid Sentence>,
        val openItems: List<@Valid Sentence>,
        val agendaId: String? = null,
        @field:Size(max = 100) val ref: String? = null,
        val completed: Boolean = false,
        val proposalIds: List<String>? = null,
        /** 안건 요약. 새 모양만 싣고, 없거나 비었으면 null 로 저장합니다(web 은 null 이면 그 줄을 비웁니다). */
        @field:Size(max = NoteAgenda.MAX_CONTENT_LENGTH) val summary: String? = null,
    ) {
        /**
         * 새 모양(회의 뒤 안건 확정)인가. 소속 명제 id 를 실었으면 그렇고, 그때 옛 칸은 비어 있어야 합니다. 새 모양은 이어 쓰는 안건이면
         * agendaId, 새 안건이면 ref 를 싣고, 이어 쓰면서 ref 도 함께 싣는 것도 받습니다(ai 가 이어 쓰는 안건에도 ref 를 싣습니다) —
         * 둘 다 없으면 누적 callback 마다 새 안건이 되어 id 가 바뀌니 하나 이상은 있어야 합니다.
         */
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
