package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentScreen
import com.heymoa.agentdelegation.application.dto.AgentScreenRequest
import com.heymoa.agentdelegation.application.dto.AgentScreenResult
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.transcription.application.TranscriptSegmentRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * 외부 에이전트가 사람을 데려갈 화면의 대상을 확인한다. **읽기만 한다** — 「회의 시작」도 노트를 만들지 않고, 사람이
 * 화면에서 시작을 눌러야 생긴다(제품 결정 「에이전트의 행동 요청은 사람을 화면으로 데려오는 데서 멈춘다」).
 *
 * 대상은 **위임한 워크스페이스 안**이어야 한다([AgentMeetingScopeHandler]). 밖이면 없는 대상과 같은 예외다.
 */
@Service
class ResolveAgentScreenService(
    private val scope: AgentMeetingScopeHandler,
    private val segments: TranscriptSegmentRepository,
) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, workspaceId: String, request: AgentScreenRequest): AgentScreenResult {
        if (request.screen == AgentScreen.NEW_MEETING) {
            val projectId = requireNotNull(request.projectId)
            scope.requireProject(userId, workspaceId, projectId)
            return AgentScreenResult.Ready(projectId, null, null)
        }
        val note = scope.requireNote(userId, workspaceId, requireNotNull(request.meetingId))
        val noteId = requireNotNull(note.id)
        return when (request.screen) {
            AgentScreen.LIVE_MEETING ->
                if (note.meetingStatus in LIVE) {
                    AgentScreenResult.Ready(note.projectId, noteId, null)
                } else {
                    AgentScreenResult.Unavailable(note.meetingStatus)
                }

            AgentScreen.REVIEW ->
                if (note.meetingStatus == MeetingStatus.ENDED) {
                    AgentScreenResult.Ready(note.projectId, noteId, null)
                } else {
                    AgentScreenResult.Unavailable(note.meetingStatus)
                }

            AgentScreen.EVIDENCE -> {
                val segmentId = requireNotNull(request.evidenceId)
                // 그 회의의 발화가 아니면 없는 대상과 같다 — 남의 회의 발화 ID 를 섞어 떠보지 못하게
                if (!segments.existsByIdAndNoteId(segmentId, noteId)) throw NoteNotFoundException()
                AgentScreenResult.Ready(note.projectId, noteId, segmentId)
            }

            AgentScreen.NEW_MEETING -> error("위에서 처리했다")
        }
    }

    private companion object {
        /** 일시정지도 진행 중인 회의다 — 화면에서 다시 이어 간다. */
        val LIVE = setOf(MeetingStatus.IN_PROGRESS, MeetingStatus.PAUSED)
    }
}
