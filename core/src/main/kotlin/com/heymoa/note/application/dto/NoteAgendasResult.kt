package com.heymoa.note.application.dto

import com.heymoa.note.domain.Agenda

data class NoteAgendasResult(val asOfSequence: Long?, val agendas: List<Agenda>)
