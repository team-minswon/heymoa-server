package com.heymoa.eventstream.application

import com.heymoa.diarization.application.event.DiarizationCompletedEvent
import com.heymoa.diarization.application.event.DiarizationFailedEvent
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.event.NoteAudioSealedAfterMeetingEndEvent
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.event.NoteMeetingStateEvent
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.UserEventHintPort
import com.heymoa.shared.application.event.MeetingAnalysisChangedEvent
import com.heymoa.shared.application.event.MeetingReviewConfirmedEvent
import com.heymoa.shared.domain.NoteChangeAspect
import com.heymoa.shared.domain.NoteChangeAspect.ANALYSIS
import com.heymoa.shared.domain.NoteChangeAspect.MEETING
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.shared.infra.UserEventStreamMetrics
import com.heymoa.shared.infra.UserEventStreamProperties
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

/**
 * 노트의 회의 상태·분석 흐름을 바꾼 사실을 커밋 뒤 `note.changed` 힌트로 낸다 (APP-1331). **롤백된 변경은 내지 않는다.**
 *
 * - `meeting`: 회의 시작·종료, 녹음 시작·중지([NoteMeetingStateEvent] 네 가지). 목록 행도 바뀌므로 `notes.changed` 도 낸다(APP-1343)
 * - `analysis`: 분석 변경 네 곳(요청 보관·콜백 저장·거절·만료, [MeetingAnalysisChangedEvent]), 회의 종료, 오디오 봉인,
 *   화자 분리 완료·실패, 검토 확정. 분석 흐름은 저장 컬럼이 아니라 원본 사실에서 계산하므로 하나라도 빠지면 그 화면이 멈춘다
 *
 * 이벤트가 워크스페이스를 싣지 않아 노트 → 프로젝트로 찾는다. 커밋 뒤라 발행 트랜잭션의 커넥션 위에서 도는 기본 키 조회 둘이고,
 * Valkey 는 기다리지 않는다(포트가 큐에 넣기만 한다). 꺼져 있으면 조회도 하지 않는다. 실패는 세고 버린다 — 본 요청은 이미
 * 커밋됐고 힌트는 유실을 허용한다(안전망 폴링이 메운다).
 */
@Component
class NoteChangedHintListener(
    private val notes: NoteRepository,
    private val projects: ProjectReader,
    private val hints: UserEventHintPort,
    private val properties: UserEventStreamProperties,
    private val metrics: UserEventStreamMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onMeetingState(event: NoteMeetingStateEvent) = emit(
        event.noteId,
        if (event is NoteMeetingEndedEvent) setOf(MEETING, ANALYSIS) else setOf(MEETING),
        // 목록 행의 상태·시계도 바뀐다(APP-1343)
        listChanged = true,
    )

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onAnalysisChanged(event: MeetingAnalysisChangedEvent) = emit(event.noteId, setOf(ANALYSIS))

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onAudioSealed(event: NoteAudioSealedAfterMeetingEndEvent) = emit(event.noteId, setOf(ANALYSIS))

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onDiarizationCompleted(event: DiarizationCompletedEvent) = emit(event.noteId, setOf(ANALYSIS))

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onDiarizationFailed(event: DiarizationFailedEvent) = emit(event.noteId, setOf(ANALYSIS))

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun onReviewConfirmed(event: MeetingReviewConfirmedEvent) = emit(event.noteId, setOf(ANALYSIS))

    private fun emit(noteId: String, aspects: Set<NoteChangeAspect>, listChanged: Boolean = false) {
        if (!properties.enabled) return
        try {
            val project = notes.findById(noteId)?.projectId?.let { projects.findById(it) }
            if (project == null) {
                // 같은 흐름에서 노트가 지워졌다. 볼 사람이 없다
                metrics.dropped(UserEventStreamMetrics.DROP_UNRESOLVED)
                return
            }
            hints.publish(UserEventHint.NoteChanged(project.workspaceId, noteId, aspects))
            if (listChanged) hints.publish(UserEventHint.NotesChanged(project.workspaceId, project.id))
        } catch (e: Exception) {
            metrics.dropped(UserEventStreamMetrics.DROP_UNRESOLVED)
            log.warn("노트 변경 힌트 건너뜀: noteId={}, exception={}", noteId, e.javaClass.simpleName)
        }
    }
}
