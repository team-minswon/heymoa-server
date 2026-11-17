package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>

    fun findAfter(
        noteId: String,
        afterStartedAtMs: Long,
        afterSequence: Long,
        /** `null` 이면 끝까지입니다. */
        limit: Long? = null,
    ): List<TranscriptSegmentProjection>

    fun findSegmentIdsByNoteId(noteId: String): List<String>
}
