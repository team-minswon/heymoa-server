package com.heymoa.diarization.application

import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Component

@Component
class LockDiarizedSegmentHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    fun lock(userId: String, noteId: String, segmentId: String) {
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)
        val segment = segmentRepository.findByNoteIdAndIdForUpdate(noteId, segmentId)
            ?: throw TranscriptSegmentNotFoundException()
        if (segment.speakerLabel == null) throw SegmentNotDiarizedException()
    }
}
