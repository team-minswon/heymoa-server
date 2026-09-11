package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.application.exception.NotMeetingStarterException
import org.springframework.stereotype.Service

/**
 * 회의 시작자가 분석을 다시 요청합니다. 흐름 상태가 분석 실패·요청 전일 때만 받습니다. 요청 행을 보관하고 이 스레드에서 보내며,
 * 전송이 실패해도 요청 행이 남아 상한이 지나면 다시 분석 실패로 보입니다. 화자 분리 복구는 여기서 하지 않습니다.
 */
@Service
class RequestMeetingAnalysisService(
    private val access: NoteAccessHandler,
    private val flow: ReadMeetingAnalysisFlowHandler,
    private val request: RequestMeetingAnalysisHandler,
) {
    operator fun invoke(userId: String, noteId: String): String {
        val note = access.requireNoteMember(userId, noteId)
        if (note.meetingStartedById != userId) throw NotMeetingStarterException()
        if (flow(noteId) !in RETRYABLE) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
        }
        return request.requestNow(userId, noteId)
    }

    companion object {
        private val RETRYABLE =
            setOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED, MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
