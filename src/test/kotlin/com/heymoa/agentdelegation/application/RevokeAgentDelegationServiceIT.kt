package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

class RevokeAgentDelegationServiceIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val resolveAgentDelegationHandler: ResolveAgentDelegationHandler,
    private val delegationStore: AgentDelegationStore,
    private val getAgentDelegations: GetAgentDelegationsService,
    private val fixtures: Fixtures,
    private val jdbc: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `회수하면 자격과 인가 기록이 지워지고 위임은 끊긴 연결로 목록에 남는다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val personal = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val authorizationId = java.util.UUID.randomUUID().toString()
        val oauth = fixtures.oauthDelegation(member.id!!, workspace.id!!, authorizationId = authorizationId)

        revokeAgentDelegationService(member.id!!, personal.delegation.delegationId)
        revokeAgentDelegationService(member.id!!, oauth.id!!)

        assertThat(
            jdbc.queryForObject(
                "SELECT count(*) FROM agent_credentials WHERE delegation_id IN (?, ?)",
                Int::class.java,
                personal.delegation.delegationId,
                oauth.id,
            ),
        ).isZero()
        assertThat(getAgentDelegations(member.id!!).map { it.delegationId to it.credentialKind })
            .containsExactlyInAnyOrder(
                personal.delegation.delegationId to AgentCredentialKind.PERSONAL_TOKEN,
                oauth.id!! to AgentCredentialKind.OAUTH,
            )
    }

    @Test
    fun `회수하면 그 토큰으로 위임을 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        revokeAgentDelegationService(member.id!!, created.delegation.delegationId)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
        val stored = requireNotNull(delegationStore.findDelegationByIdOrNull(created.delegation.delegationId))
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
