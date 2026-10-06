package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.infra.oauth.AgentOAuthEndpoints
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class GetAgentOAuthConsentServiceIT(
    private val getAgentOAuthConsentService: GetAgentOAuthConsentService,
    private val oauth: AgentOAuthTestClient,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `진행 중 요청의 에이전트 이름과 돌아갈 호스트와 요청 범위를 돌려준다`() {
        val userId = requireNotNull(fixtures.addMember(fixtures.workspace()).id)
        val client = oauth.client(name = "Claude Code (heymoa)")
        val state = oauth.pendingConsent(client.clientId, userId)

        val consent = getAgentOAuthConsentService(userId, state)

        assertThat(consent.clientName).isEqualTo("Claude Code (heymoa)")
        assertThat(consent.redirectHost).isEqualTo("127.0.0.1")
        assertThat(consent.scopes).containsExactly(AgentOAuthEndpoints.SCOPE)
    }

    @Test
    fun `없는 요청과 다른 사람의 요청은 같은 방식으로 찾을 수 없다`() {
        val workspace = fixtures.workspace()
        val me = requireNotNull(fixtures.addMember(workspace).id)
        val other = requireNotNull(fixtures.addMember(workspace, name = "다른 사람").id)
        val othersState = oauth.pendingConsent(oauth.client().clientId, other)

        assertThatThrownBy { getAgentOAuthConsentService(me, othersState) }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
        assertThatThrownBy { getAgentOAuthConsentService(me, "no-such-state") }
            .isInstanceOf(AgentOAuthRequestNotFoundException::class.java)
    }
}
