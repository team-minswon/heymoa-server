package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import java.time.Instant

class RevokeAgentDelegationServiceIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val resolveAgentDelegationHandler: ResolveAgentDelegationHandler,
    private val delegationJpaRepository: AgentDelegationJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `회수하면 그 토큰으로 위임을 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        revokeAgentDelegationService(member.id!!, created.delegation.delegationId)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
        val stored = requireNotNull(delegationJpaRepository.findByIdOrNull(created.delegation.delegationId))
        assertThat(stored.revokeReason).isEqualTo(AgentDelegationRevokeReason.USER)
    }

    @Test
    fun `두 번 회수해도 성공한다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        revokeAgentDelegationService(member.id!!, created.delegation.delegationId)

        revokeAgentDelegationService(member.id!!, created.delegation.delegationId)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
    }

    @Test
    fun `남의 위임은 없는 것과 같고 회수되지 않는다`() {
        val workspace = fixtures.workspace()
        val owner = fixtures.addMember(workspace)
        val other = fixtures.addMember(workspace, name = "다른 사람")
        val created = createAgentDelegationService(requireNotNull(owner.id), requireNotNull(workspace.id), "노트북")

        assertThatThrownBy { revokeAgentDelegationService(other.id!!, created.delegation.delegationId) }
            .isInstanceOf(AgentDelegationNotFoundException::class.java)
        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNotNull()
    }
}
