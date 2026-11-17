package com.heymoa.transcription.application

import com.heymoa.transcription.domain.TranscriptSegment

interface TranscriptSegmentRepository {
    fun save(segment: TranscriptSegment): TranscriptSegment

    fun existsByIdAndNoteId(id: String, noteId: String): Boolean

    fun nextSequence(noteId: String): Long

    fun maxEndedAtMs(transcriptionSessionId: String): Long?

    /** [untilMs] 가 null 이면 전부에서 찾습니다. */
    fun findLatest(transcriptionSessionId: String, untilMs: Long?): TranscriptSegment?

    fun findOverlapping(
        noteId: String,
        transcriptionSessionId: String,
        fromMs: Long,
        toMs: Long,
    ): List<TranscriptSegment>

    fun findAllByNoteIdOrderByStartedAtMs(noteId: String): List<TranscriptSegment>

    fun findByNoteIdAndId(noteId: String, id: String): TranscriptSegment?

    fun findAllByNoteIdAndIdIn(noteId: String, ids: Collection<String>): List<TranscriptSegment>

    fun findAllByNoteIdAndSequenceIn(noteId: String, sequences: Collection<Long>): List<TranscriptSegment>

    fun findByNoteIdAndIdForUpdate(noteId: String, id: String): TranscriptSegment?
}
