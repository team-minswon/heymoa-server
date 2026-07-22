package com.heymoa.integration.application

import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveWorkspaceMember
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DisconnectToolServiceIT(
    private val service: DisconnectToolService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `ADMIN이 연동을 해제하면 삭제된다`() {
        val fixture = saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository)
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(
                fixture.workspaceId,
                ToolProvider.LINEAR,
                fixture.userId,
                "enc-access",
                "enc-refresh",
                null,
                "read",
            ),
        )

        service(fixture.workspaceId, fixture.userId, ToolProvider.LINEAR)

        assertThat(
            toolConnectionJpaRepository.findByWorkspaceIdAndProvider(fixture.workspaceId, ToolProvider.LINEAR),
        ).isNull()
    }

    @Test
    fun `MEMBER는 연동을 해제할 수 없다`() {
        val fixture = saveWorkspaceMember(
            workspaceJpaRepository,
            userJpaRepository,
            workspaceMemberJpaRepository,
            role = WorkspaceMemberRole.MEMBER,
        )

        assertThatThrownBy { service(fixture.workspaceId, fixture.userId, ToolProvider.LINEAR) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
    }

    @Test
    fun `연동이 없으면 예외를 던진다`() {
        val fixture = saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository)

        assertThatThrownBy { service(fixture.workspaceId, fixture.userId, ToolProvider.GITHUB) }
            .isInstanceOf(IntegrationNotFoundException::class.java)
    }
}
