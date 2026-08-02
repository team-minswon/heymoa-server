package com.heymoa.note.application

import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.project.domain.Project
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.springframework.stereotype.Component

@Component
class NoteAccessHandler(
    private val noteRepository: NoteRepository,
    private val projectRepository: ProjectRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {
    fun requireProjectMember(userId: String, projectId: String): Project {
        val project = projectRepository.findById(projectId) ?: throw ProjectNotFoundException()
        return requireProjectMember(project, userId)
    }

    fun requireNoteMember(userId: String, noteId: String): Note {
        val note = noteRepository.findById(noteId) ?: throw NoteNotFoundException()
        return requireNoteMember(note, userId)
    }

    /**
     * 노트가 아니라 그 노트가 속한 워크스페이스까지 알아야 할 때 — 참여자 멤버십 검증이 그렇다.
     *
     * **락을 잡는다.** 참여자 전체 교체는 DELETE 후 INSERT인데, 참여자가 비어 있거나 두 요청이
     * 서로 다른 사람을 지우면 DELETE끼리 겹치는 행이 없어 서로를 막지 못한다. 그러면 동시 PUT
     * 둘의 결과가 합집합이 되어 **어느 쪽 요청의 목록도 아닌 상태**가 남는다.
     */
    fun requireNoteProjectForUpdate(userId: String, noteId: String): Project {
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        return requireProjectMember(userId, note.projectId)
    }

    fun requireNoteMemberForUpdate(userId: String, noteId: String): Note {
        val note = noteRepository.findByIdForUpdate(noteId) ?: throw NoteNotFoundException()
        return requireNoteMember(note, userId)
    }

    private fun requireNoteMember(note: Note, userId: String): Note {
        requireProjectMember(userId, note.projectId)
        return note
    }

    private fun requireProjectMember(project: Project, userId: String): Project {
        workspaceMemberRepository.findByWorkspaceIdAndUserId(project.workspaceId, userId)
            ?: throw WorkspaceNotFoundException()
        return project
    }
}
