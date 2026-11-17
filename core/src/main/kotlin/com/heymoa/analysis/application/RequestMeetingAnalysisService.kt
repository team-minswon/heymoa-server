package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestResult
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service

@Service
class RequestMeetingAnalysisService(
    private val access: NoteAccessHandler,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val request: RequestMeetingAnalysisHandler,
) {
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisRequestResult {
        access.requireNoteMember(userId, noteId)
        val requestId = request.requestNowRetryable(userId, noteId)
        return MeetingAnalysisRequestResult(requestId, flow(noteId))
    }
}
