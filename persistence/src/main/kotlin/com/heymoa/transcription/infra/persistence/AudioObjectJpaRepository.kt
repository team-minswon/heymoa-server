package com.heymoa.transcription.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface AudioObjectJpaRepository : JpaRepository<AudioObjectEntity, String> {
    fun findFirstByTranscriptionSessionIdOrderByFirstChunkSeqAsc(transcriptionSessionId: String): AudioObjectEntity?

    fun findAllByTranscriptionSessionIdOrderByCaptureStartSamplesAsc(
        transcriptionSessionId: String,
    ): List<AudioObjectEntity>

    @Query(
        "select o from AudioObjectEntity o, TranscriptionSessionEntity s " +
            "where o.transcriptionSessionId = s.id and s.noteId = :noteId " +
            "order by s.startedAt asc, o.captureStartSamples asc",
    )
    fun findAllByNoteIdOrderByCapture(noteId: String): List<AudioObjectEntity>

    @Query(
        "select count(o) > 0 from AudioObjectEntity o, TranscriptionSessionEntity s " +
            "where o.transcriptionSessionId = s.id and s.noteId = :noteId",
    )
    fun existsByNoteId(noteId: String): Boolean
}
