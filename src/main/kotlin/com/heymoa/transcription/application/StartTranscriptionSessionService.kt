package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.TranscriptionProperties
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class StartTranscriptionSessionService(
    private val noteAccessHandler: NoteAccessHandler,
    private val transcriptionSessionRepository: TranscriptionSessionRepository,
    private val clock: Clock,
    private val transcriptionProperties: TranscriptionProperties,
) {
    @Transactional
    operator fun invoke(command: StartTranscriptionSessionCommand): TranscriptionSessionResult {
        noteAccessHandler.requireNoteMemberForUpdate(command.userId, command.noteId)
        val now = clock.instant()
        transcriptionSessionRepository.findOpenByNoteId(command.noteId)?.let { open ->
            if (open.status == TranscriptionSessionStatus.READY && !open.readyExpiresAt.isAfter(now)) {
                open.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
                transcriptionSessionRepository.flush()
            } else {
                throw ActiveTranscriptionSessionException()
            }
        }
        val format = command.audioFormat
        val session = TranscriptionSession.create(
            command.noteId,
            format.mimeType,
            format.sampleRate,
            format.channels,
            now.plus(transcriptionProperties.readyTimeout),
        )
        return TranscriptionSessionResult.from(transcriptionSessionRepository.save(session))
    }
}
