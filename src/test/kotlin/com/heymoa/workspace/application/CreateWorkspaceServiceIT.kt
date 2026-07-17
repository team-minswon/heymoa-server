package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CreateWorkspaceServiceIT(
    private val createWorkspaceService: CreateWorkspaceService,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var workspaceMemberRepository: WorkspaceMemberRepository

    @Test
    fun `멤버십 저장이 실패하면 워크스페이스도 롤백한다`() {
        val defaultWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("기본 워크스페이스"))
        val user = userJpaRepository.saveAndFlush(
            User("홍길동", "rollback-create@example.com", null, requireNotNull(defaultWorkspace.id)),
        )
        val workspaceCount = workspaceJpaRepository.count()
        every { workspaceMemberRepository.save(any()) } throws IllegalStateException("멤버십 저장 실패")
        val command =
            CreateWorkspaceCommand(
                userId = requireNotNull(user.id),
                name = "제품팀",
                description = null,
            )

        assertThatThrownBy { createWorkspaceService(command) }
            .hasMessageContaining("멤버십 저장 실패")
        assertThat(workspaceJpaRepository.count()).isEqualTo(workspaceCount)
        assertThat(userJpaRepository.findById(requireNotNull(user.id)).orElseThrow().defaultWorkspaceId)
            .isEqualTo(defaultWorkspace.id)
    }
}
