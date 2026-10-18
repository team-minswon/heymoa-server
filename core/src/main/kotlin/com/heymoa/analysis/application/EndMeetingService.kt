package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.note.application.MeetingStarterHandler
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.dto.NoteResult
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.domain.EndBlock
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.application.OpenTranscriptionSessionCleanupHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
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
    private val transactionTemplate: TransactionTemplate,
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
    operator fun invoke(userId: String, noteId: String): NoteResult {
        // 끊긴 녹음을 종료가 봉인할 때를 위해 S3 를 먼저 맞춘다. S3 호출이라 잠그는 트랜잭션 밖이고, 멤버가 아니면 부르지 않는다
        noteAccessHandler.requireNoteMember(userId, noteId)
        openSessionCleanupHandler.reconcileStreamlessSession(noteId, caller = "end")
        return requireNotNull(transactionTemplate.execute { end(userId, noteId) })
    }

    private fun end(userId: String, noteId: String): NoteResult {
        val (ended, project) = noteAccessHandler.requireNoteWithProjectForUpdate(userId, noteId)
        when (ended.endBlock { openSessionCleanupHandler.isRecording(noteId) }) {
            EndBlock.ALREADY_ENDED -> throw MeetingAlreadyEndedException()
            EndBlock.NOT_STARTED -> throw MeetingNotStartedException()
            EndBlock.RECORDING -> throw MeetingRecordingException()
            null -> Unit
        }
        ended.endMeeting(clock.instant())
        // 여기 남은 열린 세션은 만료된 READY 뿐이다. 열린 세션 정리는 ENDED 에서 pause 하지 않는다.
        openSessionCleanupHandler.interruptOpenSession(ended, TranscriptionSessionEndReason.MEETING_ENDED)
        // @LastModifiedDate는 flush 때 갱신된다. PostgreSQL timestamp는 마이크로초까지
        // 저장하므로, 메모리의 나노초 값을 그대로 응답하면 직후 GET과 달라질 수 있다.
        // 노트 모델은 변경 감지로 저장되지 않아 여기서 저장하며, DB 가 저장한 그대로 되읽은 모델을 응답에 쓴다.
        val note = noteRepository.saveAndRefresh(ended)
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
        log.info("회의 종료 완료: userId={}, noteId={}", userId, noteId)
        return NoteResult.from(
            note,
            project,
            meetingStarterHandler.resolve(note, project.workspaceId),
            timing,
            noteParticipantHandler.resolve(noteId),
        )
    }
}
