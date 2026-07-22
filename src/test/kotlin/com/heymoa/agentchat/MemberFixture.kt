package com.heymoa.agentchat

import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import java.util.UUID

data class MemberFixture(val workspaceId: String, val userId: String, val noteId: String)

/** 워크스페이스 멤버 유저 + 그 워크스페이스의 노트를 저장한다. */
fun saveMemberWithNote(
    workspaceJpaRepository: WorkspaceJpaRepository,
    userJpaRepository: UserJpaRepository,
    memberJpaRepository: WorkspaceMemberJpaRepository,
    projectJpaRepository: ProjectJpaRepository,
    noteJpaRepository: NoteJpaRepository,
): MemberFixture {
    val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
    val user = userJpaRepository.saveAndFlush(
        User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
    )
    memberJpaRepository.saveAndFlush(
        WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
    )
    val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
    val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
    return MemberFixture(requireNotNull(workspace.id), requireNotNull(user.id), requireNotNull(note.id))
}

/** 기존 워크스페이스에 멤버 유저를 하나 더 추가하고 그 userId를 반환한다. */
fun addWorkspaceMember(
    userJpaRepository: UserJpaRepository,
    memberJpaRepository: WorkspaceMemberJpaRepository,
    workspaceId: String,
): String {
    val user = userJpaRepository.saveAndFlush(
        User("테스트2", "${UUID.randomUUID()}@example.com", null, workspaceId),
    )
    memberJpaRepository.saveAndFlush(
        WorkspaceMember(workspaceId, requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
    )
    return requireNotNull(user.id)
}
