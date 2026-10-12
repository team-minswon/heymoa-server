package com.heymoa.analysis.application.dto

import com.heymoa.note.domain.Agenda
import com.heymoa.proposal.domain.Proposal
import java.time.Instant

/** 끝난 노트 하나와 그 안건 행(정본 순서), 명제 현재 판(철회 포함, 처음 나온 순서)입니다. */
data class EndedMeeting(
    val noteId: String,
    val title: String,
    val startedAt: Instant,
    val agendas: List<Agenda>,
    val heads: List<Proposal>,
)
