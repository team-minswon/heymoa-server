package com.heymoa.transcription.application

import com.heymoa.transcription.application.dto.TranscriptSegmentProjection

interface TranscriptQueryDao {
    fun findAllByNoteId(noteId: String): List<TranscriptSegmentProjection>
}
