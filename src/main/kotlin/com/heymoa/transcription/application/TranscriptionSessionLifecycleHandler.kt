package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class TranscriptionSessionLifecycleHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val clock: Clock,
    private val eventPublisher: ApplicationEventPublisher,
    private val noteRepository: NoteRepository,
) {
    @Transactional(readOnly = true)
    fun requireConnectable(userId: String, sessionId: String): String {
        val session = sessionRepository.findById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMember(userId, session.noteId)
        requireStarter(note, userId)
        if (session.status != TranscriptionSessionStatus.READY) {
            throw TranscriptionSessionNotActiveException()
        }
        return session.noteId
    }

    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun activate(userId: String, sessionId: String): ActivatedTranscriptionSession {
        val snapshot = sessionRepository.findById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, snapshot.noteId)
        requireStarter(note, userId)
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw TranscriptionSessionNotActiveException()
        }
        if (session.status != TranscriptionSessionStatus.READY) {
            throw TranscriptionSessionNotActiveException()
        }
        val now = clock.instant()
        if (session.isReadyExpired(now)) {
            session.interrupt(TranscriptionSessionEndReason.READY_TIMEOUT, now)
            note.pauseMeeting()
            throw TranscriptionSessionNotActiveException()
        }
        // 앞선 세션들의 길이 합이 이 세션의 회의 축 원점이다. 여기서 확정해 두면 이 세션이
        // 저장하는 모든 발화가 같은 원점을 쓴다.
        session.activate(
            now,
            sessionRepository.sumEndedDurationMs(session.noteId),
            CaptureContract.SAMPLE_RATE,
            CaptureContract.CHANNEL_COUNT,
        )
        eventPublisher.publishEvent(
            NoteRecordingStartedEvent(session.noteId, requireNotNull(session.id)),
        )
        return ActivatedTranscriptionSession.from(session)
    }

    /** 세션 생성뿐 아니라 WS 연결·활성화 경로에서도 시작자만 녹음을 제어할 수 있다 (세션이 있으면 시작자는 항상 기록돼 있음). */
    private fun requireStarter(note: Note, userId: String) {
        if (note.meetingStartedById != userId) {
            throw NotMeetingStarterException()
        }
    }

    @Transactional
    fun complete(sessionId: String): TranscriptionSessionResult {
        val snapshot = sessionRepository.findById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteRepository.findByIdForUpdate(snapshot.noteId)
            ?: throw TranscriptionSessionNotFoundException()
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) {
            return TranscriptionSessionResult.from(session)
        }
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        session.complete(clock.instant())
        note.pauseMeeting()
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(session.noteId, requireNotNull(session.id)),
        )
        return TranscriptionSessionResult.from(session)
    }

    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason) {
        val snapshot = sessionRepository.findById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(snapshot.noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) return
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
            session.interrupt(reason, clock.instant())
            note.pauseMeeting()
            if (wasActive) {
                eventPublisher.publishEvent(
                    NoteRecordingStoppedEvent(session.noteId, requireNotNull(session.id)),
                )
            }
        }
    }
}
