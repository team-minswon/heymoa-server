package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.time.Instant

class GetAgentDelegationUsagesServiceIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val getAgentDelegationUsagesService: GetAgentDelegationUsagesService,
    private val usageRepository: AgentDelegationUsageRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `내 연결의 도구 호출만 최근 것부터 보이고 회수한 뒤에도 남는다`() {
        val workspace = fixtures.workspace()
        val me = fixtures.addMember(workspace)
        val mine = delegate(requireNotNull(me.id), requireNotNull(workspace.id))
        val other = delegate(me.id!!, workspace.id!!)
        record(mine, "list_projects", AT, resultCount = 3)
        record(mine, null, AT.plusSeconds(1)) // 연결 확인·도구 목록 — 보이지 않는다
        record(mine, "get_project_item", AT.plusSeconds(2), AgentDelegationUsageOutcome.FAILED)
        record(other, "list_open_tasks", AT.plusSeconds(3))
        revokeAgentDelegationService(me.id!!, mine)

        val result = getAgentDelegationUsagesService(me.id!!, mine)

        assertThat(result.items.map { it.toolName }).containsExactly("get_project_item", "list_projects")
        assertThat(result.items.map { it.outcome })
            .containsExactly(AgentDelegationUsageOutcome.FAILED, AgentDelegationUsageOutcome.SUCCEEDED)
        assertThat(result.items.map { it.resultCount }).containsExactly(null, 3)
        assertThat(result.hasMore).isFalse()
        assertThat(result.nextUsageId).isNull()
    }

    @Test
    fun `같은 시각의 호출이 있어도 쪽을 넘기며 빠짐도 겹침도 없다`() {
        val workspace = fixtures.workspace()
        val me = fixtures.addMember(workspace)
        val delegationId = delegate(requireNotNull(me.id), requireNotNull(workspace.id))
        val total = GetAgentDelegationUsagesService.PAGE_SIZE.toInt() + 5
        // 셋씩 같은 시각 — 시각만 비교하면 쪽 경계에 걸린 것이 빠진다
        val recorded = (0 until total).map { record(delegationId, "list_projects", AT.plusSeconds(it / 3L)) }

        val first = getAgentDelegationUsagesService(me.id!!, delegationId)
        val second =
            getAgentDelegationUsagesService(me.id!!, delegationId, first.nextOccurredAt, first.nextUsageId)

        assertThat(first.items).hasSize(GetAgentDelegationUsagesService.PAGE_SIZE.toInt())
        assertThat(first.hasMore).isTrue()
        assertThat(second.hasMore).isFalse()
        assertThat((first.items + second.items).map { it.usageId }).containsExactlyInAnyOrderElementsOf(recorded)
        assertThat((first.items + second.items).map { it.occurredAt }).isSortedAccordingTo(reverseOrder())
    }

    @Test
    fun `남의 연결은 같은 워크스페이스의 관리자에게도 없는 연결과 같다`() {
        val workspace = fixtures.workspace()
        val owner = fixtures.addMember(workspace)
        val admin = fixtures.addMember(workspace, name = "관리자", role = WorkspaceMemberRole.ADMIN)
        val delegationId = delegate(requireNotNull(owner.id), requireNotNull(workspace.id))
        record(delegationId, "list_projects", AT)

        assertThatThrownBy { getAgentDelegationUsagesService(requireNotNull(admin.id), delegationId) }
            .isInstanceOf(AgentDelegationNotFoundException::class.java)
        assertThatThrownBy { getAgentDelegationUsagesService(admin.id!!, "0HZX2K7M9Q4BD") }
            .isInstanceOf(AgentDelegationNotFoundException::class.java)
    }

    private fun delegate(userId: String, workspaceId: String) =
        createAgentDelegationService(userId, workspaceId, "노트북").delegation.delegationId

    private fun record(
        delegationId: String,
        toolName: String?,
        at: Instant,
        outcome: AgentDelegationUsageOutcome = AgentDelegationUsageOutcome.SUCCEEDED,
        resultCount: Int? = null,
    ): String = requireNotNull(
        usageRepository.save(AgentDelegationUsage(delegationId, toolName, outcome, resultCount, 5, at)).id,
    )

    companion object {
        private val AT: Instant = Instant.parse("2026-10-01T09:00:00Z")
    }
}
