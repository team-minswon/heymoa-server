package com.heymoa.analysis.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.application.withLogContext
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.shared.infra.AnalysisRequestMetrics
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

@Component
class RecordExpiredAnalysisRequestsHandler(
    private val meetings: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val properties: AnalysisProperties,
    private val metrics: AnalysisRequestMetrics,
    private val meetingLog: MeetingAnalysisLifecycle,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val productEvent: RecordNoteProductEventHandler,
    private val transactionTemplate: TransactionTemplate,
) {
    fun record(now: Instant): Int {
        val byNote = meetings.findExpiryCandidateIds(now.minus(properties.requestTimeout))
            .mapNotNull { meetings.findById(it) }
            .groupBy({ it.noteId }, { it.id })
        val meeting = byNote.keys.sorted().sumOf { noteId ->
            withLogContext(LogContext.NOTE_ID to noteId) {
                transactionTemplate.execute { expireNote(noteId, byNote.getValue(noteId), now) } ?: 0
            }
        }
        if (meeting > 0) {
            afterCommit { metrics.expired(AnalysisRequestMetrics.KIND_MEETING, meeting) }
            meetingLog.expired(meeting)
        }
        return meeting
    }

    private fun expireNote(noteId: String, requestIds: List<String>, now: Instant): Int {
        notes.findByIdForUpdate(noteId) ?: return 0
        val expired = requestIds.filter { meetings.markExpired(it, now) == 1 }
        if (expired.isEmpty()) return 0
        changed(noteId)
        expired.mapNotNull { meetings.findById(it) }.forEach {
            productEvent(
                ProductEventName.MEETING_ANALYSIS_FAILED,
                it.noteId,
                it.requestedBy,
                mapOf("reason" to "expired"),
            )
        }
        return expired.size
    }
}
