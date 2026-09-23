package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.note.application.MeetingStarterHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class EndMeetingService(
    private val noteAccessHandler: NoteAccessHandler,
    private val meetingStarterHandler: MeetingStarterHandler,
    private val noteParticipantHandler: NoteParticipantHandler,
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **응답이 갱신된 노트다.** 전에는 204 였고, 그래서 화면이 종료 뒤 상태를 **스스로 지어내
     * 캐시에 썼다** — 종료 시각은 브라우저의 `Date.now()` 였다. 시계가 서로 다른 두 사람이
     * 같은 회의를 다른 길이로 본다.
     *
     * 조립에 SELECT 셋이 는다(시작자·세션 집계·참여자). 「추가 조회 0」이 아니다 —
     * 대신 화면이 종료 직후 노트를 다시 받던 왕복이 사라지고, 무엇보다 **지어낸 값이 사라진다.**
     */
    @Transactional
    operator fun invoke(userId: String, noteId: String): NoteResult {
        val (note, project) = noteAccessHandler.requireNoteWithProjectForUpdate(userId, noteId)
        if (note.meetingStatus == MeetingStatus.ENDED) {
            throw MeetingAlreadyEndedException()
        }
        if (note.meetingStatus == MeetingStatus.NOT_STARTED) {
            throw MeetingNotStartedException()
        }
        note.endMeeting(clock.instant())
        // 정지 이벤트도 커밋될 최종 상태를 싣는다. 열린 세션 정리는 ENDED 에서 pause 하지 않는다.
        openSessionCleanupHandler.interruptOpenSession(note, TranscriptionSessionEndReason.MEETING_ENDED)
        // @LastModifiedDate는 flush 때 갱신된다. PostgreSQL timestamp는 마이크로초까지
        // 저장하므로, 메모리의 나노초 값을 그대로 응답하면 직후 GET과 달라질 수 있다.
        noteRepository.flush()
        noteRepository.refresh(note)
        val timing = noteQueryDao.findTimingSnapshotByNoteId(noteId)
        eventPublisher.publishEvent(
            NoteMeetingEndedEvent(
                noteId,
                note.meetingStatus,
                note.meetingStartedAt,
                timing.recordedDurationMs,
                // 종료가 열린 세션을 닫은 뒤다 — 남은 활성 세션이 없다.
                activeSessionStartedAt = null,
            ),
        )
        log.info("회의 종료: userId={}, noteId={}", userId, noteId)
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note),
            timing,
            noteParticipantHandler.resolve(noteId),
        )
    }
}
