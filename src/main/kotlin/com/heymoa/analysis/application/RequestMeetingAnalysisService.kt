package com.heymoa.analysis.application

import com.heymoa.analysis.application.dto.MeetingAnalysisRequestResult
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisFlowStatus
import com.heymoa.note.application.NoteAccessHandler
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
    /**
     * 요청 뒤의 흐름 상태를 같이 돌려준다.
     *
     * **화면이 이 값을 스스로 정하고 있었다** — 202 에 요청 id 만 실려서, 다음 상태를 추측해
     * 캐시에 써 넣고 폴링이 따라오기를 기다렸다. 추측이 틀리면 버튼이 잠깐 거짓을 말한다.
     *
     * 조회가 하나 는다. 요청 직후의 상태는 요청 전과 다르므로 위에서 읽은 값을 재활용할 수
     * 없다 — 그것을 돌려주면 방금 한 일이 반영 안 된 값이다.
     */
    operator fun invoke(userId: String, noteId: String): MeetingAnalysisRequestResult {
        access.requireNoteMember(userId, noteId)
        if (flow(noteId) !in RETRYABLE) {
            throw MeetingAnalysisRequestConflictException(MeetingAnalysisConflictReason.FLOW_NOT_RETRYABLE)
        }
        val requestId = request.requestNow(userId, noteId)
        return MeetingAnalysisRequestResult(requestId, flow(noteId))
    }

    companion object {
        private val RETRYABLE =
            setOf(MeetingAnalysisFlowStatus.ANALYSIS_FAILED, MeetingAnalysisFlowStatus.NOT_REQUESTED)
    }
}
