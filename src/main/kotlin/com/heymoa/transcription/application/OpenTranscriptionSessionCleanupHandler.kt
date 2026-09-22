package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.Note
import com.heymoa.note.domain.RecordingSeal
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 회의 종료 전 열린 전사 세션을 닫는다. 호출자는 `EndMeeting` 하나이고 그 트랜잭션에 참여한다.
 *
 * **전에는 ACTIVE 세션을 409 로 거절했다.** 그것이 web 에게 「STOMP `stop` → `completed` 대기 →
 * REST 종료」 순서를 강제했고, 그 순서가 어디선가 어긋나면 회의가 워치독이 돌 때까지 물렸다.
 * 거절 대신 닫는다.
 *
 * **닫기만 하면 안 된다.** 세션을 닫는 다른 세 경로는 전부 봉인 도장과 정지 이벤트를 같이
 * 남긴다. 여기서만 빠지면 `recordingSeal` 이 null(= 아직 판정 전)로 굳고 화면은 녹음이 멈춘 줄
 * 모른다. 워치독과 같은 규칙을 쓴다 — `stop` 을 못 받았으니 [RecordingSeal.TRUNCATED] 다.
 */
@Component
class OpenTranscriptionSessionCleanupHandler(
    private val sessionRepository: TranscriptionSessionRepository,
    private val audioObjectRepository: AudioObjectRepository,
    private val clock: Clock,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun interruptOpenSession(note: Note, endReason: TranscriptionSessionEndReason) {
        val noteId = requireNotNull(note.id) { "저장된 노트 ID가 없습니다." }
        val open = sessionRepository.findOpenByNoteIdForUpdate(noteId) ?: return
        val wasActive = open.status == TranscriptionSessionStatus.ACTIVE
        val closedAt = clock.instant()
        open.interrupt(endReason, closedAt)
        if (wasActive) {
            // 소리가 실제로 흐르고 있던 세션만 봉인과 정지 통지가 필요하다. READY 는 한 조각도
            // 안 받았으므로 자를 것도, 멈췄다고 알릴 것도 없다.
            note.seal(RecordingSeal.TRUNCATED)
            // **소리가 남았다는 사실을 여기서 표시한다.** 보통은 스트림이 `sealAudio` 에서
            // 찍는데 그것은 이 트랜잭션보다 **늦다** — 스트림이 자기 차례에 가서야 세션이
            // 닫힌 것을 안다. 그런데 회의 종료 이벤트의 화자 분리 소비자는 **같은 트랜잭션에서
            // 즉시** 돌면서 이 값을 본다. 안 찍으면 첫 녹음 도중 종료한 회의는 「소리 없음」으로
            // 영구히 건너뛰어지고, 뒤늦은 봉인은 그 이벤트를 다시 내지 않는다.
            if (audioObjectRepository.existsByNoteId(noteId)) note.markAudioRetained()
            eventPublisher.publishEvent(
                NoteRecordingStoppedEvent(
                    noteId,
                    requireNotNull(open.id),
                    // 종료가 부르는 자리다. 노트의 상태는 곧 ENDED 가 되지만 이 시점엔 아직
                    // 안 바뀌었다 — `EndMeetingService` 가 이 뒤에 찍는다. 있는 그대로 싣는다.
                    note.meetingStatus,
                    note.meetingStartedAt,
                    open.recordedDurationMsAt(closedAt),
                    activeSessionStartedAt = null,
                ),
            )
        }
        log.info(
            "회의 종료로 전사 세션을 닫습니다: noteId={}, sessionId={}, wasActive={}, endReason={}",
            noteId,
            open.id,
            wasActive,
            endReason,
        )
    }
}
