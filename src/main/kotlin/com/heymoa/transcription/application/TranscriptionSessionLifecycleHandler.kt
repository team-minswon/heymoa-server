package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.application.dto.ActivatedTranscriptionSession
import com.heymoa.transcription.application.dto.TranscriptionSessionResult
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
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
        noteAccessHandler.requireNoteMember(userId, session.noteId)
        requireSessionOwner(session, userId)
        if (session.status != TranscriptionSessionStatus.READY) {
            throw TranscriptionSessionNotActiveException()
        }
        return session.noteId
    }

    @Transactional(noRollbackFor = [TranscriptionSessionNotActiveException::class])
    fun activate(userId: String, sessionId: String): ActivatedTranscriptionSession {
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        requireSessionOwner(session, userId)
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
            // **여기서 아무 이벤트도 안 나가던 자리다.** `noRollbackFor` 라 이 상태 변경은
            // 커밋되는데, 노트가 IN_PROGRESS → PAUSED 로 바뀐 것을 아무도 모른다. 소켓을 못 연
            // 그 브라우저는 예외를 받아서 알지만, **같은 노트를 보고 있는 다른 사람들은
            // 30초 폴링이 돌 때까지 회의가 진행 중인 줄 안다.**
            eventPublisher.publishEvent(
                NoteRecordingStoppedEvent(
                    noteId,
                    sessionId,
                    note.meetingStatus,
                    note.meetingStartedAt,
                    session.recordedDurationMsAt(now),
                    activeSessionStartedAt = null,
                ),
            )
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
        // 이 값의 기존 정의가 `min(전사 세션의 startedAt)` 이었다. 컬럼으로 올렸으니 같은
        // 자리에서 찍는다 — 그래야 조회와 이벤트가 같은 값을 말한다.
        if (note.meetingStartedAt == null) {
            note.markMeetingStartedAt(sessionRepository.findEarliestStartedAt(session.noteId) ?: now)
        }
        eventPublisher.publishEvent(
            NoteRecordingStartedEvent(
                session.noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.meetingStartedAt,
                // 이 세션은 방금 열렸다 — 길이는 앞선 세션들의 합 그대로다.
                session.noteOffsetMs ?: 0,
                now,
            ),
        )
        return ActivatedTranscriptionSession.from(session)
    }

    /**
     * 이 세션의 오디오를 보내는 기기의 주인만 그 스트림을 연결하고 활성화한다.
     *
     * **근거가 세션으로 옮겨왔다.** 전에는 노트의 회의 시작자를 봤는데, 그 한 컬럼이 마이크
     * 소유·재개 권한·회의록 관리를 한꺼번에 뜻해서 「회의를 끝낼 사람이 없다」가 됐다.
     * 남의 마이크를 못 끄는 것만이 진짜 제약이고, 그것은 세션에 적혀 있어야 한다.
     *
     * **소유자가 null 이면 막지 않는다.** 배포 창에서 구 버전 인스턴스가 만든 세션이 그렇다 —
     * 컬럼은 이미 있는데 그 코드는 안 채운다. 막으면 **그 창에 시작한 녹음이 전부 연결에
     * 실패한다.** 노트 멤버 검사는 이미 위에서 지났으므로, 그 창의 세션은 예전과 같은 수준의
     * 보호(= 멤버면 연결)를 받는다. READY 는 분 단위로 만료하니 창이 닫히면 같이 사라진다.
     */
    private fun requireSessionOwner(session: TranscriptionSession, userId: String) {
        val owner = session.startedByUserId ?: return
        if (owner != userId) {
            throw NotSessionOwnerException()
        }
    }

    /**
     * 워치독이 읽는 시각을 남긴다. 스트림 핸들러가 눌러서 부른다.
     *
     * 잠그지 않는 대신 **ACTIVE 인 행만** 갱신한다. 엔티티를 읽어 쓰면 읽기와 쓰기 사이에
     * 워치독이 닫은 세션을 스냅샷의 ACTIVE 로 되돌린다.
     *
     * 그래서 **갱신된 행이 0이면 그 세션은 이미 닫힌 것**이고, 이 값이 스트림이 스스로 접는
     * 근거가 된다. 회의 종료가 세션을 닫게 되면서 「DB 는 닫혔는데 오디오는 계속 나가는」
     * 상태가 처음으로 가능해졌는데, 그것을 알 길이 이미 도는 이 갱신 안에 있었다 — 조회가 안 는다.
     */
    @Transactional
    fun touchChunk(sessionId: String): Boolean = sessionRepository.touchChunk(sessionId, clock.instant())

    @Transactional(readOnly = true)
    fun isActive(sessionId: String): Boolean = sessionRepository.isActive(sessionId)

    /**
     * 세션의 소리 길이와 **봉인 도장**을 굳힌다 (APP-416·417). **종료 직전에** 부른다.
     *
     * 상태를 안 바꾼다 — 종료는 [complete]·[interrupt] 가 한다. 둘로 나눈 이유는 중단 경로가
     * 여럿이라 그 전부에 길이를 끼워 넣으면 한 곳을 빠뜨리기 때문이다.
     *
     * 이미 끝난 세션이면 조용히 넘어간다. 워치독이 먼저 닫은 뒤 이 호출이 오는 순서가 있다.
     */
    @Transactional
    fun sealAudio(
        sessionId: String,
        audioSamples: Long,
        captureSpanSamples: Long,
        finalChunkSeq: Int?,
        seal: RecordingSeal,
    ) {
        // **잠그는 순서는 `회의 → 세션` 이다.** 반대로 잡으면 워치독·복구와 엇갈린다 — 저쪽은
        // 노트를 잠그고 그다음 세션을 기다린다. 여기가 희생되면 예외가 삼켜져 **오디오 길이와
        // 봉인이 조용히 저장되지 않는다.** 노트 id 는 잠그지 않고 읽어서 얻는다(`complete` 와
        // 같은 방법이다). **id 만 읽는다** — 엔티티를 실으면 잠근 뒤 재조회가 그 스냅샷을 돌려줘
        // 그 사이 닫힌 세션을 옛 상태로 덮는다.
        val noteId = sessionRepository.findNoteIdById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        val wasUnsealed = session.audioSamples == null
        val firstRetainedAudio = !note.audioRetained && audioSamples > 0
        session.recordAudio(audioSamples, captureSpanSamples)
        if (finalChunkSeq != null) session.recordFinalChunkSeq(finalChunkSeq)
        // 소리가 하나라도 남았으면 노트에 표시한다. 이 값이 false 면 PRO-32 가 조립할 것이 없다.
        if (audioSamples > 0) note.markAudioRetained()
        note.seal(seal)
        if (note.meetingStatus == MeetingStatus.ENDED && (wasUnsealed || firstRetainedAudio)) {
            eventPublisher.publishEvent(NoteAudioSealedAfterMeetingEndEvent(noteId))
        }
    }

    @Transactional
    fun complete(sessionId: String): TranscriptionSessionResult {
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteRepository.findByIdForUpdate(noteId)
            ?: throw TranscriptionSessionNotFoundException()
        val session = sessionRepository.findByIdForUpdate(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) {
            return TranscriptionSessionResult.from(session)
        }
        if (session.status != TranscriptionSessionStatus.ACTIVE) {
            throw TranscriptionSessionNotActiveException()
        }
        val completedAt = clock.instant()
        session.complete(completedAt)
        note.pauseMeeting()
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(
                session.noteId,
                requireNotNull(session.id),
                note.meetingStatus,
                note.meetingStartedAt,
                session.recordedDurationMsAt(completedAt),
                // 방금 닫았다 — 열린 세션이 없다.
                activeSessionStartedAt = null,
            ),
        )
        return TranscriptionSessionResult.from(session)
    }

    @Transactional
    fun interrupt(sessionId: String, reason: TranscriptionSessionEndReason) {
        val noteId = sessionRepository.findNoteIdById(sessionId) ?: return
        val note = noteRepository.findByIdForUpdate(noteId) ?: return
        val session = sessionRepository.findByIdForUpdate(sessionId) ?: return
        if (note.meetingStatus == MeetingStatus.ENDED || session.status.isTerminal()) return
        if (session.status == TranscriptionSessionStatus.READY ||
            session.status == TranscriptionSessionStatus.ACTIVE
        ) {
            val wasActive = session.status == TranscriptionSessionStatus.ACTIVE
            val interruptedAt = clock.instant()
            session.interrupt(reason, interruptedAt)
            note.pauseMeeting()
            if (wasActive) {
                eventPublisher.publishEvent(
                    NoteRecordingStoppedEvent(
                        session.noteId,
                        requireNotNull(session.id),
                        note.meetingStatus,
                        note.meetingStartedAt,
                        session.recordedDurationMsAt(interruptedAt),
                        activeSessionStartedAt = null,
                    ),
                )
            }
        }
    }
}
