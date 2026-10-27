package com.heymoa.proposal.application.dto

import com.heymoa.shared.domain.Language

data class NoteTranscriptStateProjection(
    val meetingEnded: Boolean,
    val maxSequence: Long,
    val language: Language? = null,
)
