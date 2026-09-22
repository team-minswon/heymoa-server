package com.heymoa.transcription.application

import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteRecordingStartedEvent
import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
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
        val noteId = sessionRepository.findNoteIdById(sessionId)
            ?: throw TranscriptionSessionNotFoundException()
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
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

    /**
     * 워치독이 읽는 시각을 남긴다. 스트림 핸들러가 눌러서 부른다.
     *
     * 잠그지 않는 대신 **ACTIVE 인 행만** 갱신한다. 엔티티를 읽어 쓰면 읽기와 쓰기 사이에
     * 워치독이 닫은 세션을 스냅샷의 ACTIVE 로 되돌린다.
     */
    @Transactional
    fun touchChunk(sessionId: String) {
        sessionRepository.touchChunk(sessionId, clock.instant())
    }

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
        session.recordAudio(audioSamples, captureSpanSamples)
        if (finalChunkSeq != null) session.recordFinalChunkSeq(finalChunkSeq)
        // 소리가 하나라도 남았으면 노트에 표시한다. 이 값이 false 면 PRO-32 가 조립할 것이 없다.
        if (audioSamples > 0) note.markAudioRetained()
        note.seal(seal)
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
        session.complete(clock.instant())
        note.pauseMeeting()
        eventPublisher.publishEvent(
            NoteRecordingStoppedEvent(session.noteId, requireNotNull(session.id)),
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
