package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.AGENT_STATE
import com.heymoa.support.oauth.AgentOAuthTestClient.Companion.CALLBACK
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class DenyAgentOAuthConsentServiceIT(
    private val denyAgentOAuthConsentService: DenyAgentOAuthConsentService,
    private val oauth: AgentOAuthTestClient,
    private val fixtures: Fixtures,
    private val delegations: AgentDelegationJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `거절하면 아무것도 만들지 않고 진행 중 기록을 지우고 access_denied 로 돌려보낸다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val client = oauth.client()
        val state = oauth.pendingConsent(client.clientId, userId)

        val redirectUri = denyAgentOAuthConsentService(userId, state)

        assertThat(redirectUri).startsWith("$CALLBACK?")
        assertThat(oauth.queryParam(redirectUri, "error")).isEqualTo("access_denied")
        assertThat(oauth.queryParam(redirectUri, "state")).isEqualTo(AGENT_STATE)
        assertThat(oauth.queryParam(redirectUri, "code")).isNull()
        assertThat(delegations.findAll().count { it.userId == userId }).isZero()
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from oauth2_authorization where registered_client_id = ?",
                Int::class.java,
                client.id,
            ),
        ).isZero()
    }

    @Test
    fun `다른 사람의 요청은 거절할 수 없다`() {
        val workspace = fixtures.workspace()
        val me = requireNotNull(fixtures.addMember(workspace).id)
        val other = requireNotNull(fixtures.addMember(workspace, name = "다른 사람").id)
        val othersState = oauth.pendingConsent(oauth.client().clientId, other)

        assertThatThrownBy { denyAgentOAuthConsentService(me, othersState) }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
    }
}
