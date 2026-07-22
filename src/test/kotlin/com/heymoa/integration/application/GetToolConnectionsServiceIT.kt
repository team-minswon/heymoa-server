package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveWorkspaceMember
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetToolConnectionsServiceIT(
    private val service: GetToolConnectionsService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `연동 상태를 provider별로 연동자 이름과 함께 반환한다`() {
        val fixture = saveWorkspaceMember(
            workspaceJpaRepository,
            userJpaRepository,
            workspaceMemberJpaRepository,
            name = "김민수",
        )
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(fixture.workspaceId, ToolProvider.LINEAR, fixture.userId, "enc", null, null, "read"),
        )

        val statuses = service(fixture.workspaceId, fixture.userId).associateBy { it.provider }

        assertThat(statuses.keys).containsExactlyInAnyOrder(ToolProvider.LINEAR, ToolProvider.GITHUB)
        assertThat(statuses.getValue(ToolProvider.LINEAR).connected).isTrue()
        assertThat(statuses.getValue(ToolProvider.LINEAR).connectedBy).isEqualTo("김민수")
        assertThat(statuses.getValue(ToolProvider.GITHUB).connected).isFalse()
        assertThat(statuses.getValue(ToolProvider.GITHUB).connectedBy).isNull()
    }

    @Test
    fun `워크스페이스 멤버가 아니면 워크스페이스 없음 예외를 던진다`() {
        val fixture = saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository)
        val outsider = saveWorkspaceMember(workspaceJpaRepository, userJpaRepository, workspaceMemberJpaRepository)

        assertThatThrownBy { service(fixture.workspaceId, outsider.userId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
