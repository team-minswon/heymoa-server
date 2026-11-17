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
