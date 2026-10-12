package com.heymoa.note.presentation.api.dto

import com.heymoa.note.application.dto.NoteAgendasResult
import com.heymoa.note.domain.Agenda

/** 노트의 안건 목록. 회의 중과 회의 뒤가 같은 모양이고, 웹과 ai 가 함께 읽습니다. */
data class NoteAgendasResponse(val asOfSequence: Long?, val agendas: List<AgendaResponse>) {
    data class AgendaResponse(
        val agendaId: String,
        val title: String,
        val completed: Boolean,
        val proposalIds: List<String>,
        val description: List<SentenceResponse>,
        val conclusions: List<SentenceResponse>,
        val openItems: List<SentenceResponse>,
    )

    data class SentenceResponse(val text: String, val proposalIds: List<String>)

    companion object {
        fun from(result: NoteAgendasResult) = NoteAgendasResponse(result.asOfSequence, result.agendas.map(::agenda))

        private fun agenda(agenda: Agenda) = AgendaResponse(
            agendaId = requireNotNull(agenda.id) { "저장된 안건만 응답에 싣습니다" },
            title = agenda.title,
            completed = agenda.completed,
            proposalIds = agenda.proposalIds,
            description = agenda.description.map(::sentence),
            conclusions = agenda.conclusions.map(::sentence),
            openItems = agenda.openItems.map(::sentence),
        )

        private fun sentence(sentence: Agenda.Sentence) = SentenceResponse(sentence.text, sentence.proposalIds)
    }
}
