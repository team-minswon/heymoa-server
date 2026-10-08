package com.heymoa.transcription.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface TranscriptGapJpaRepository : JpaRepository<TranscriptGapEntity, String> {
    @Query(
        "select g from TranscriptGapEntity g, TranscriptionSessionEntity s " +
            "where g.transcriptionSessionId = s.id and s.noteId = :noteId " +
            "order by s.startedAt asc, g.startedAtMs asc",
    )
    fun findAllByNoteId(noteId: String): List<TranscriptGapEntity>
}
