package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.dto.NoteTranscriptStateProjection
import com.heymoa.shared.domain.Language
import com.querydsl.core.annotations.QueryProjection

/** Querydsl 이 읽는 행이다. 포트에는 [NoteTranscriptStateProjection] 으로 나간다. */
data class NoteTranscriptStateRow @QueryProjection constructor(
    val meetingEnded: Boolean,
    val maxSequence: Long,
    val language: String?,
) {
    fun toProjection(): NoteTranscriptStateProjection =
        NoteTranscriptStateProjection(meetingEnded, maxSequence, language?.let(Language::of))
}
