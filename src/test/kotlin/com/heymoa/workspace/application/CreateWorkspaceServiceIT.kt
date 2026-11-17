package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.WorkspaceStore
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class CreateWorkspaceServiceIT(
    private val createWorkspaceService: CreateWorkspaceService,
    private val workspaceStore: WorkspaceStore,
) : AbstractIntegrationTest() {
    @Test
    fun `멤버십 저장이 실패하면 워크스페이스도 롤백한다`() {
        val command = CreateWorkspaceCommand(userId = "0HZX2K7M9Q4AC", name = "제품팀", description = null)

        assertThatThrownBy { createWorkspaceService(command) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(workspaceStore.count()).isZero()
    }
}
