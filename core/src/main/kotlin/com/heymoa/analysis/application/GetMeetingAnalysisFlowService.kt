package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisFlowResult
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetMeetingAnalysisFlowService(
    private val access: NoteAccessHandler,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val capture: CaptureMeetingAnalysisRequestHandler,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisFlowResult {
        access.requireNoteMember(userId, noteId)
        val current = flow.flow(noteId)
        val retryable = capture.retryDecision(
            noteId,
            current,
        ) is CaptureMeetingAnalysisRequestHandler.RetryDecision.Accept
        return MeetingAnalysisFlowResult(current, retryable)
    }
}
