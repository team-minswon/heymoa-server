package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentMeetingDetail
import com.heymoa.note.application.NoteDetailHandler
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 읽는 회의 하나의 상세 — 화면 노트 상세와 같은 조립에 검토 상태를 더한다. 「이 회의 항목이 왜 안 보이나」에
 * 「검토 대기」라고 답할 수 있게 하려는 것이다. 회의는 위임한 워크스페이스 안이어야 한다([AgentMeetingScopeHandler]).
 */
@Service
class GetAgentMeetingService(
    private val scope: AgentMeetingScopeHandler,
    private val details: NoteDetailHandler,
    private val reviews: AgentMeetingReviewReader,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, meetingId: String): AgentMeetingDetail {
        val (note, project) = scope.requireNoteWithProject(userId, workspaceId, meetingId)
        return AgentMeetingDetail(details.read(note, project), reviews.read(meetingId).state)
    }
}
