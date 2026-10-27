package com.heymoa.transcription.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface TranscriptSegmentJpaRepository : JpaRepository<TranscriptSegmentEntity, String> {
    fun existsByIdAndNoteId(id: String, noteId: String): Boolean

    @Query("select coalesce(max(g.sequence), 0) from TranscriptSegmentEntity g where g.noteId = :noteId")
    fun maxSequence(noteId: String): Long

    @Query(
        "select max(g.endedAtMs) from TranscriptSegmentEntity g where g.transcriptionSessionId = :transcriptionSessionId",
    )
    fun maxEndedAtMs(transcriptionSessionId: String): Long?

    fun findFirstByTranscriptionSessionIdOrderByEndedAtMsDesc(transcriptionSessionId: String): TranscriptSegmentEntity?

    fun findFirstByTranscriptionSessionIdAndEndedAtMsLessThanEqualOrderByEndedAtMsDesc(
        transcriptionSessionId: String,
        endedAtMs: Long,
    ): TranscriptSegmentEntity?

    @Query(
        "select g from TranscriptSegmentEntity g where g.noteId = :noteId " +
            "and g.transcriptionSessionId = :transcriptionSessionId " +
            "and g.startedAtMs <= :toMs and g.endedAtMs > :fromMs",
    )
    fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegmentEntity>

    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegmentEntity>

    fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegmentEntity?

    fun findAllByNoteIdAndIdIn(noteId: String, ids: Collection<String>): List<TranscriptSegmentEntity>

    fun findAllByNoteIdAndSequenceIn(noteId: String, sequences: Collection<Long>): List<TranscriptSegmentEntity>

    /** 이유는 `TranscriptSegmentRepository.findByNoteIdAndIdForUpdate`. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from TranscriptSegmentEntity s where s.noteId = :noteId and s.id = :id")
    fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegmentEntity?
}
