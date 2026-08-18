package com.heymoa.transcription.infra.persistence

import com.heymoa.transcription.domain.TranscriptSegment
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query

interface TranscriptSegmentJpaRepository : JpaRepository<TranscriptSegment, String> {
    /** `sequence` 의 범위가 세션 내 → 노트 내로 바뀌었다. */
    @Query("select coalesce(max(g.sequence), 0) from TranscriptSegment g where g.noteId = :noteId")
    fun maxSequence(noteId: String): Long

    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment>
}
