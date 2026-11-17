package com.heymoa.analysis.application.dto

import com.heymoa.note.domain.Agenda
import com.heymoa.proposal.domain.Proposal
import java.time.Instant

data class EndedMeeting(
    val noteId: String,
    val title: String,
    val startedAt: Instant,
    val agendas: List<Agenda>,
    val heads: List<Proposal>,
)
