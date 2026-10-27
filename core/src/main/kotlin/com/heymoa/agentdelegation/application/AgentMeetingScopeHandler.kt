package com.heymoa.agentdelegation.application

import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Component

/**
 * 외부 에이전트가 넘긴 회의·프로젝트를 **위임한 워크스페이스 안**으로 묶는다. 노트 접근 확인(`NoteAccessHandler`)은 그 사람이
 * 노트의 워크스페이스 멤버인지만 보므로, 여러 워크스페이스에 속한 사람의 위임으로 다른 워크스페이스의 회의가 열리지 않게 여기서
 * 막는다. 밖이면 없는 대상과 같은 예외다 — 남의 ID 가 있는지 떠볼 수 없게.
 *
 * MCP 의 회의·프로젝트 단위 서비스는 모두 이것을 먼저 부른다. 도구가 따로 부르게 두면 하나라도 빠뜨렸을 때 샌다.
 */
@Component
class AgentMeetingScopeHandler(
    private val access: WorkspaceAccessHandler,
    private val projects: ProjectRepository,
    private val notes: NoteRepository,
) {
    fun requireNote(userId: String, workspaceId: String, meetingId: String): Note {
        access.requireMember(workspaceId, userId)
        val note = notes.findById(meetingId) ?: throw NoteNotFoundException()
        projects.findByIdAndWorkspaceId(note.projectId, workspaceId) ?: throw NoteNotFoundException()
        return note
    }

    fun requireProject(userId: String, workspaceId: String, projectId: String) {
        access.requireMember(workspaceId, userId)
        projects.findByIdAndWorkspaceId(projectId, workspaceId) ?: throw ProjectNotFoundException()
    }
}
