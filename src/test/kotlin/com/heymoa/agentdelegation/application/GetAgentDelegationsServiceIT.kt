package com.heymoa.agentdelegation.application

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
        assertThat(listed.map { it.tokenHint }).containsExactly(newer.delegation.tokenHint, older.delegation.tokenHint)
    }
}
