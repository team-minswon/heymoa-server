package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class GetAgentDelegationsServiceIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val getAgentDelegationsService: GetAgentDelegationsService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `내 위임만 워크스페이스와 상관없이 최근 것부터 보이고 회수한 것도 남는다`() {
        val first = fixtures.workspace(name = "첫 팀")
        val second = fixtures.workspace(name = "둘째 팀")
        val me = fixtures.addMember(first)
        fixtures.member(second, me, WorkspaceMemberRole.MEMBER)
        val someone = fixtures.addMember(first, name = "다른 사람")
        val older = createAgentDelegationService(requireNotNull(me.id), requireNotNull(first.id), "노트북")
        val newer = createAgentDelegationService(me.id!!, requireNotNull(second.id), "데스크톱")
        createAgentDelegationService(requireNotNull(someone.id), first.id!!, "남의 것")
        revokeAgentDelegationService(me.id!!, older.delegation.delegationId)

        val listed = getAgentDelegationsService(me.id!!)

        assertThat(listed.map { it.delegationId })
            .containsExactly(newer.delegation.delegationId, older.delegation.delegationId)
        assertThat(listed.map { it.workspaceName }).containsExactly("둘째 팀", "첫 팀")
        assertThat(listed.map { it.status })
            .containsExactly(AgentDelegationStatus.ACTIVE, AgentDelegationStatus.REVOKED)
        assertThat(listed[1].revokeReason).isEqualTo(AgentDelegationRevokeReason.USER)
        // 끊으면 자격이 지워져 토큰 앞자리도 사라진다(APP-1420). 종류는 남는다
        assertThat(listed.map { it.tokenHint }).containsExactly(newer.delegation.tokenHint, null)
        assertThat(listed[1].credentialKind).isEqualTo(older.delegation.credentialKind)
    }

    /** APP-886: OAuth 동의로 만든 연결도 같은 목록에 종류와 함께 보인다. 개인 토큰이 없으니 앞자리도 없다. */
    @Test
    fun `OAuth 로 만든 연결은 자격 종류가 OAUTH 이고 토큰 앞자리가 없다`() {
        val workspace = fixtures.workspace()
        val me = fixtures.addMember(workspace)
        val personal = createAgentDelegationService(requireNotNull(me.id), requireNotNull(workspace.id), "노트북")
        val oauth = fixtures.oauthDelegation(me.id!!, workspace.id!!, name = "Claude Code")

        val listed = getAgentDelegationsService(me.id!!).associateBy { it.delegationId }

        assertThat(listed.getValue(requireNotNull(oauth.id)).credentialKind).isEqualTo(AgentCredentialKind.OAUTH)
        assertThat(listed.getValue(oauth.id!!).tokenHint).isNull()
        assertThat(listed.getValue(oauth.id!!).name).isEqualTo("Claude Code")
        assertThat(listed.getValue(personal.delegation.delegationId).credentialKind)
            .isEqualTo(AgentCredentialKind.PERSONAL_TOKEN)
    }
}
