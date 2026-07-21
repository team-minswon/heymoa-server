package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class TranscriptionSessionLifecycleHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun requireConnectable(userId: String, sessionId: String) {
        val session = sessionRepository.findById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        noteAccessHandler.requireNoteMember(userId, session.noteId)
        if (session.status != TranscriptionSessionStatus.READY) {
            throw TranscriptionSessionNotActiveException()
        }
    }

    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun activate(userId: String, sessionId: String): ActivatedTranscriptionSession {
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMember(userId, session.noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw TranscriptionSessionNotActiveException()
        }
        val now = clock.instant()
        if (!session.readyExpiresAt.isAfter(now)) {
            session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
            throw TranscriptionSessionNotActiveException()
        }
        if (session.status != TranscriptionSessionStatus.READY) {
            throw TranscriptionSessionNotActiveException()
        }
        session.activate(now)
        return ActivatedTranscriptionSession.from(session)
    }

    @Transactional
    fun complete(sessionId: String): TranscriptionSessionResult {
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        session.complete(clock.instant())
        return TranscriptionSessionResult.from(session)
    }

    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason) {
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            session.interrupt(reason, clock.instant())
        }
    }
}
