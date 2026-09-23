package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Instant

/** 호출자가 노트와 열린 세션을 이 순서로 잠근 트랜잭션에서 부른다. */
@Component
class InterruptOpenTranscriptionSessionHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val eventPublisher: ApplicationEventPublisher,
) {
    /** ACTIVE만 봉인하고 알린다. READY에는 남은 오디오가 없다. */
    fun interrupt(
        note: Note,
        session: TranscriptionSession,
        reason: TranscriptionSessionEndReason,
        closedAt: Instant,
    ): Boolean {
        val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
        session.interrupt(reason, closedAt)
        note.pauseMeeting()
        if (wasActive) {
            val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
            if (note.meetingStartedAt == null) {
                sessionRepository.findEarliestStartedAt(noteId)?.let(note::markMeetingStartedAt)
            }
            note.seal(RecordingSeal.TRUNCATED)
            // 스트림이 나중에 봉인하거나 이미 사라졌어도, 종료 소비자는 이 트랜잭션에서 값을 본다.
            if (audioObjectRepository.existsByNoteId(noteId)) note.markAudioRetained()
            eventPublisher.publishEvent(
                NoteRecordingStoppedEvent(
                    noteId,
                    requireNotNull(session.id),
                    note.meetingStatus,
                    note.meetingStartedAt,
                    session.recordedDurationMsAt(closedAt),
                    activeSessionStartedAt = null,
                ),
            )
        }
        return wasActive
    }
}
