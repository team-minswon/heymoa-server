package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.infra.persistence.ToolConnectionEntity
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetToolConnectionsServiceIT(
    private val service: GetToolConnectionsService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    /** tool_connections는 workspaces/users FK + 멤버 권한 검증이 있으므로 워크스페이스 멤버를 먼저 저장한다. */
    private fun fixture(name: String = "테스트"): Pair<String, String> = fixtures.workspace().let { workspace ->
        requireNotNull(workspace.id) to
            requireNotNull(fixtures.addMember(workspace, name, WorkspaceMemberRole.ADMIN).id)
    }

    @Test
    fun `연동 상태를 provider별로 연동자 이름과 함께 반환한다`() {
        // 이름은 아래에서 connectedBy로 단언하므로 고정한다.
        val (workspaceId, userId) = fixture(name = "김민수")
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnectionEntity.from(
                ToolConnection.create(workspaceId, ToolProvider.LINEAR, userId, "enc", null, null, "read"),
            ),
        )

        val statuses = service(workspaceId, userId).associateBy { it.provider }

        assertThat(statuses.keys).containsExactlyInAnyOrder(ToolProvider.LINEAR, ToolProvider.GITHUB)
        assertThat(statuses.getValue(ToolProvider.LINEAR).connected).isTrue()
        assertThat(statuses.getValue(ToolProvider.LINEAR).connectedBy).isEqualTo("김민수")
        assertThat(statuses.getValue(ToolProvider.GITHUB).connected).isFalse()
        assertThat(statuses.getValue(ToolProvider.GITHUB).connectedBy).isNull()
    }

    @Test
    fun `워크스페이스 멤버가 아니면 워크스페이스 없음 예외를 던진다`() {
        val (workspaceId, _) = fixture()
        val (_, outsiderId) = fixture()

        assertThatThrownBy { service(workspaceId, outsiderId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
    }
}
