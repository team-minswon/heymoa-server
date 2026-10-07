package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptGap
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface TranscriptGapJpaRepository : JpaRepository<TranscriptGap, String> {
    @Query(
        "select g from TranscriptGap g, TranscriptionSessionEntity s " +
            "where g.transcriptionSessionId = s.id and s.noteId = :noteId " +
            "order by s.startedAt asc, g.startedAtMs asc",
    )
    fun findAllByNoteId(noteId: String): List<TranscriptGap>
}
