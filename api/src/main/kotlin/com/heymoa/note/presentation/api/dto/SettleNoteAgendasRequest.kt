package com.heymoa.note.presentation.api.dto

import com.fasterxml.jackson.annotation.JsonIgnore
import com.heymoa.note.domain.AgendaSettlement
import jakarta.validation.Valid
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import com.heymoa.note.domain.Agenda as DomainAgenda

/** 회의 중 확정 하나. 안건 목록 전체이고, 목록에 없는 명제는 소속이 없습니다. */
data class SettleNoteAgendasRequest(@field:Min(0) val asOfSequence: Long?, val agendas: List<@Valid Agenda>) {
    /** 이어 쓰면 [agendaId], 새 안건이면 둘 다 비우거나 [ref] 를 싣습니다. */
    data class Agenda(
        val agendaId: String?,
        @field:Size(max = REF_MAX_LENGTH) val ref: String?,
        @field:NotBlank @field:Size(max = DomainAgenda.MAX_CONTENT_LENGTH) val title: String,
        val completed: Boolean,
        val proposalIds: List<String>,
    ) {
        /** 이어 쓰는 안건에 ref 까지 실으면 ref 가 말없이 버려지므로 거절합니다. */
        @JsonIgnore
        @AssertTrue
        fun isIdOrRef() = agendaId == null || ref == null

        fun toDraft() = AgendaSettlement.Draft(agendaId, ref, title, completed, proposalIds)
    }

    fun toDrafts() = agendas.map { it.toDraft() }

    companion object {
        /** `note_agendas.source_ref` 길이. */
        const val REF_MAX_LENGTH = 100
    }
}
