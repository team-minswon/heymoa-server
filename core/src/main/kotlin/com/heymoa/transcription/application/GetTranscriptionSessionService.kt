package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetTranscriptionSessionService(
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val noteAccessHandler: NoteAccessHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, sessionId: String): TranscriptionSessionResult {
        val session = transcriptionSessionRepository.findById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        noteAccessHandler.requireNoteMember(userId, session.noteId)
        return TranscriptionSessionResult.from(session)
    }
}
