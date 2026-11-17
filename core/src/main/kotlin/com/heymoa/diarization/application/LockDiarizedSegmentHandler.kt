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
        // 노트를 먼저 잠근다. `DeleteNoteService` 는 노트를 잠근 뒤 CASCADE 로 발화를 기다리고, 지정 INSERT 의 FK 검사도
        // 노트에 `FOR KEY SHARE` 를 잡는다 — 발화를 먼저 잠그면 둘이 맞물린다
        noteAccessHandler.requireNoteProjectForUpdate(userId, noteId)
        val segment = segmentRepository.findByNoteIdAndIdForUpdate(noteId, segmentId)
            ?: throw TranscriptSegmentNotFoundException()
        if (segment.speakerLabel == null) throw SegmentNotDiarizedException()
    }
}
