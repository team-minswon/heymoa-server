package com.heymoa.integration.application

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveUserId
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetToolConnectionsServiceIT(
    private val service: GetToolConnectionsService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `연동 상태를 provider별로 반환한다`() {
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(userId, ToolProvider.LINEAR, "enc", null, null, "read"),
        )

        val statuses = service(userId).associateBy { it.provider }

        assertThat(statuses.keys).containsExactlyInAnyOrder(ToolProvider.LINEAR, ToolProvider.GITHUB)
        assertThat(statuses.getValue(ToolProvider.LINEAR).connected).isTrue()
        assertThat(statuses.getValue(ToolProvider.LINEAR).scope).isEqualTo("read")
        assertThat(statuses.getValue(ToolProvider.GITHUB).connected).isFalse()
    }
}
