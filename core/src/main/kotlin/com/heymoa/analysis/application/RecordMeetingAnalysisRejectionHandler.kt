package com.heymoa.analysis.application

import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.exception.AiResultInvalidException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class RecordMeetingAnalysisRejectionHandler(
    private val requests: MeetingAnalysisRequestRepository,
    private val lifecycle: MeetingAnalysisLifecycle,
    private val changed: PublishMeetingAnalysisChangedHandler,
    private val clock: Clock,
    private val productEvent: RecordNoteProductEventHandler,
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    operator fun invoke(requestId: String, error: AiResultInvalidException) {
        val request = requests.findByIdForUpdate(requestId) ?: return
        if (request.reject(clock.instant(), "rules=${error.rules}, fields=${error.fields}")) {
            requests.save(request)
            lifecycle.rejected(requestId, request.noteId, request.createdAt)
            productEvent(
                ProductEventName.MEETING_ANALYSIS_FAILED,
                request.noteId,
                request.requestedBy,
                mapOf("reason" to "rejected"),
            )
            changed(request.noteId)
        }
    }
}
