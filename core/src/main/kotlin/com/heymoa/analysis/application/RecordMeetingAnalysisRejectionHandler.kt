package com.heymoa.analysis.application

import com.heymoa.note.application.RecordNoteProductEventHandler
import com.heymoa.shared.application.MeetingAnalysisLifecycle
import com.heymoa.shared.application.ProductEventName
import com.heymoa.shared.application.exception.AiResultInvalidException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 콜백을 계약 위반으로 거절했다고 요청 행에 남깁니다. ai 는 400 뒤 다시 보내지 않으므로, 남기지 않으면 흐름 상태가
 * 상한까지 분석 중으로 보입니다. 수신의 트랜잭션은 400 으로 롤백되므로 따로 커밋합니다.
 */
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
            requests.save(request) // 흐름 알림이 거절을 읽으므로 그 앞에 저장한다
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
