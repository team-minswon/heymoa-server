package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.application.dto.CreateWorkspaceCommand
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class CreateWorkspaceServiceIT(
    private val createWorkspaceService: CreateWorkspaceService,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `멤버십 저장이 실패하면 워크스페이스도 롤백한다`() {
        // 없는 사용자다 — `fk_workspace_members_user` 가 flush 때 잡는다. 목으로 던지게 하면
        // 롤백은 보이지만 **JPA 가 실제로 어디서 터지는지**는 안 보이고, 목 하나가 컨텍스트
        // 캐시 키를 갈라 스프링을 한 벌 더 띄운다.
        val command = CreateWorkspaceCommand(userId = "0HZX2K7M9Q4AC", name = "제품팀", description = null)

        assertThatThrownBy { createWorkspaceService(command) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
        assertThat(workspaceJpaRepository.count()).isZero()
    }
}
