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

    /** 삭제(노트 → 세션 CASCADE)와 직렬화합니다. 리스 갱신(`FOR NO KEY UPDATE`)과는 겹치지 않습니다. */
    @Query(value = "select id from transcription_sessions where id = :sessionId for key share", nativeQuery = true)
    fun lockSessionForKeyShare(sessionId: String): String?
}
