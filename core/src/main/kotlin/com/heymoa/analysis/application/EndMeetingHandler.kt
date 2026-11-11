package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.dto.NoteTimingSnapshot
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.EndBlock
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 행위자와 무관한 회의 종료(APP-1316). 사람의 종료(`EndMeetingService`)와 시스템의 자동 종료(`AutoEndPausedMeetingService`)가
 * 같이 부른다. **부르는 쪽이 노트를 잠근 트랜잭션 안에서만** 부른다 — 잠금·멤버 확인·S3 정합·응답 조립은 부르는 쪽 몫이다.
 *
 * 종료 가드 → `endMeeting` → 남은 열린 세션(만료된 READY) 정리 → 저장(DB 정밀도로 되읽음) → [NoteMeetingEndedEvent] 순서다.
 * 동기 리스너가 노트를 읽으므로 이벤트는 저장한 **뒤에** 낸다. 분석 접수는 그 이벤트의 커밋 뒤 리스너가 한다.
 */
@Component
class EndMeetingHandler(
    private val noteQueryDao: NoteQueryDao,
    private val noteRepository: NoteRepository,
    private val openSessionCleanupHandler: OpenTranscriptionSessionCleanupHandler,
    private val eventPublisher: ApplicationEventPublisher,
    private val clock: Clock,
) {
    data class Ended(val note: Note, val timing: NoteTimingSnapshot)

    fun end(locked: Note): Ended {
        val noteId = requireNotNull(locked.id)
        when (locked.endBlock { openSessionCleanupHandler.isRecording(noteId) }) {
            EndBlock.ALREADY_ENDED -> throw MeetingAlreadyEndedException()
            EndBlock.NOT_STARTED -> throw MeetingNotStartedException()
            EndBlock.RECORDING -> throw MeetingRecordingException()
            null -> Unit
        }
        locked.endMeeting(clock.instant())
        // 여기 남은 열린 세션은 만료된 READY 뿐이다. 열린 세션 정리는 ENDED 에서 pause 하지 않는다.
        openSessionCleanupHandler.interruptOpenSession(locked, TranscriptionSessionEndReason.MEETING_ENDED)
        // @LastModifiedDate는 flush 때 갱신된다. PostgreSQL timestamp는 마이크로초까지
        // 저장하므로, 메모리의 나노초 값을 그대로 응답하면 직후 GET과 달라질 수 있다.
        // 노트 모델은 변경 감지로 저장되지 않아 여기서 저장하며, DB 가 저장한 그대로 되읽은 모델을 응답에 쓴다.
        val note = noteRepository.saveAndRefresh(locked)
        val timing = noteQueryDao.findTimingSnapshotByNoteId(noteId)
        eventPublisher.publishEvent(
            NoteMeetingEndedEvent(
                noteId,
                note.meetingStatus,
                note.displayStartedAt,
                timing.recordedDurationMs,
                // 종료가 열린 세션을 닫은 뒤다 — 남은 활성 세션이 없다.
                activeSessionStartedAt = null,
            ),
        )
        return Ended(note, timing)
    }
}
