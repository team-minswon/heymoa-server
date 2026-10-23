package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.shared.application.ProjectReader
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.domain.ProjectView
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

@Component
class NoteAccessHandler(
    private val noteRepository: NoteRepository,
    private val projectReader: ProjectReader,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    fun requireProjectMember(userId: String, projectId: String): ProjectView {
        val project = projectReader.findById(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    /**
     * 프로젝트 삭제가 프로젝트를 `FOR UPDATE` 로 잠그고 노트가 있나 보므로, 생성은 같은 행을 `FOR SHARE` 로 읽는다.
     * 삭제가 이기면 여기서 프로젝트 없음, 생성이 이기면 삭제가 노트 있음으로 끝난다 — FK 위반 500 이 아니다(APP-1389).
     */
    fun requireProjectMemberForNoteCreation(userId: String, projectId: String): ProjectView {
        val project = projectReader.findByIdForShare(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    fun requireNoteMember(userId: String, noteId: String): Note = requireNoteWithProject(userId, noteId).note

    /**
     * 사람이 지우는 경로. 승인이 프로젝트 → 노트 순서로 잠그므로, 삭제도 같은 순서로 잠급니다. 노트는 워크스페이스 관리자만
     * 지웁니다(PRO-69, APP-1377) — 멤버가 아니면 404, 멤버지만 관리자가 아니면 403 이고 아무것도 바뀌지 않습니다.
     */
    fun requireNoteAdminForDeletion(userId: String, noteId: String): NoteWithProject {
        val initial = requireNoteWithProject(userId, noteId)
        val project = projectReader.findByIdForUpdate(initial.project.id) ?: throw ProjectNotFoundException()
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        val member = workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        if (member.role != WorkspaceMemberRole.ADMIN) throw WorkspaceAccessDeniedException()
        return NoteWithProject(note, project)
    }

    /**
     * 사람 권한을 보지 않는 시스템 삭제(워크스페이스 삭제)의 잠금. 사람 경로와 같은 프로젝트 → 노트 순서다. 그사이 지워졌으면
     * null 이다 — 같은 노트를 두 번 지워도 성공으로 넘어간다(멱등).
     */
    fun lockNoteForSystemDeletion(noteId: String): NoteWithProject? {
        val note = noteRepository.findById(noteId) ?: return null
        val project = projectReader.findByIdForUpdate(note.projectId) ?: return null
        val locked = noteRepository.findByIdForUpdate(noteId) ?: return null
        return NoteWithProject(locked, project)
    }

    /**
     * 검증이 이미 읽은 [ProjectView] 를 버리지 않고 같이 돌려준다.
     *
     * **기존 시그니처를 바꾸지 않고 함수를 더한다.** `requireNoteMember` 의 반환 타입을 바꾸면
     * 호출부 스물몇 곳과 mockk 스텁이 전부 깨지는데, 그중 프로젝트 값이 필요한 곳은 셋뿐이다.
     */
    fun requireNoteWithProject(userId: String, noteId: String): NoteWithProject {
        val note = noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return NoteWithProject(note, requireProjectMember(userId, note.projectId))
    }

    /**
     * 노트가 아니라 그 노트가 속한 워크스페이스까지 알아야 할 때 — 참여자 멤버십 검증이 그렇다.
     *
     * **락을 잡는다.** 참여자 전체 교체는 DELETE 후 INSERT인데, 참여자가 비어 있거나 두 요청이
     * 서로 다른 사람을 지우면 DELETE끼리 겹치는 행이 없어 서로를 막지 못한다. 그러면 동시 PUT
     * 둘의 결과가 합집합이 되어 **어느 쪽 요청의 목록도 아닌 상태**가 남는다.
     */
    fun requireNoteProjectForUpdate(userId: String, noteId: String): ProjectView =
        requireNoteWithProjectForUpdate(userId, noteId).project

    fun requireNoteMemberForUpdate(userId: String, noteId: String): Note =
        requireNoteWithProjectForUpdate(userId, noteId).note

    /**
     * 노트를 잠그고 멤버 행을 `FOR SHARE` 로 확인한다(잠금 순서 노트 → 멤버 행). 탈퇴·워크스페이스 삭제가 멤버 행을 지운 뒤 열린 녹음을
     * 확인하므로, 이 길로 시작한 녹음은 그 확인에 반드시 보이거나 「멤버 아님」으로 막힌다(PRO-69).
     */
    fun requireNoteWithProjectForUpdate(userId: String, noteId: String): NoteWithProject {
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        val project = projectReader.findById(note.projectId) ?: throw ProjectNotFoundException()
        workspaceMemberRepository.findByWorkspaceIdAndUserIdForShare(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return NoteWithProject(note, project)
    }

    private fun requireProjectMember(project: ProjectView, userId: String): ProjectView {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return project
    }

    data class NoteWithProject(val note: Note, val project: ProjectView)
}
