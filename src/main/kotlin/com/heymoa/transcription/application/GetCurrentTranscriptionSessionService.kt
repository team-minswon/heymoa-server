package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GetCurrentTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): TranscriptionSessionResult? {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val session = transcriptionSessionRepository.findOpenByNoteId(noteId) ?: return null
        if (session.status == TranscriptionSessionStatus.READY && !session.readyExpiresAt.isAfter(clock.instant())) {
            return null
        }
        return TranscriptionSessionResult.from(session)
    }
}
