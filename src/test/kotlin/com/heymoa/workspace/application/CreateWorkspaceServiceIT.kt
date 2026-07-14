package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.ninjasquad.springmockk.SpykBean
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class CreateWorkspaceServiceIT(
    private val createWorkspaceService: CreateWorkspaceService,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @SpykBean
    private lateinit var workspaceMemberRepository: WorkspaceMemberRepository

    @Test
    fun `멤버십 저장이 실패하면 워크스페이스도 롤백한다`() {
        every { workspaceMemberRepository.save(any()) } throws IllegalStateException("멤버십 저장 실패")
        val command =
            CreateWorkspaceCommand(
                userId = "0HZX2K7M9Q4AC",
                name = "제품팀",
                description = null,
            )

        assertThatThrownBy { createWorkspaceService(command) }
            .hasMessageContaining("멤버십 저장 실패")
        assertThat(workspaceJpaRepository.count()).isZero()
    }
}
