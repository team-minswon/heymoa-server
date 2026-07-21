package com.heymoa.integration.application

import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.persistence.ToolConnectionJpaRepository
import com.heymoa.integration.saveUserId
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class DisconnectToolServiceIT(
    private val service: DisconnectToolService,
    private val toolConnectionJpaRepository: ToolConnectionJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `연동을 해제하면 삭제된다`() {
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)
        toolConnectionJpaRepository.saveAndFlush(
            ToolConnection.create(userId, ToolProvider.LINEAR, "enc-access", "enc-refresh", null, "read"),
        )

        service(userId, ToolProvider.LINEAR)

        assertThat(toolConnectionJpaRepository.findByUserIdAndProvider(userId, ToolProvider.LINEAR)).isNull()
    }

    @Test
    fun `연동이 없으면 예외를 던진다`() {
        val userId = saveUserId(workspaceJpaRepository, userJpaRepository)

        assertThatThrownBy { service(userId, ToolProvider.GITHUB) }
            .isInstanceOf(IntegrationNotFoundException::class.java)
    }
}
