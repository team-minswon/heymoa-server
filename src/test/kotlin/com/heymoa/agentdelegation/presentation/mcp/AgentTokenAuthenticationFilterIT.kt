package com.heymoa.agentdelegation.presentation.mcp

import com.heymoa.agentdelegation.application.AgentDelegationUsageHandler
import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.agentdelegation.application.RevokeAgentDelegationService
import com.heymoa.agentdelegation.application.RevokeWorkspaceAgentDelegationService
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.WorkspaceMemberStore
import com.heymoa.support.mcp.McpTestClient
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class AgentTokenAuthenticationFilterIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val changeWorkspaceAgentAccessService: ChangeWorkspaceAgentAccessService,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val revokeWorkspaceAgentDelegationService: RevokeWorkspaceAgentDelegationService,
    private val delegationStore: AgentDelegationStore,
    private val workspaceMemberStore: WorkspaceMemberStore,
    private val jdbcTemplate: JdbcTemplate,
    private val mcp: McpTestClient,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `토큰이 없거나 틀리거나 회수·만료됐거나 멤버가 아니거나 워크스페이스에서 껐거나 관리자가 끊었으면 모두 같은 401 이다`() {
        val revoked = delegation("회수")
        revokeAgentDelegationService(revoked.userId, revoked.delegationId)
        val expired = delegation("만료")
        jdbcTemplate.update(
            "update agent_delegations set expires_at = now() - interval '1 minute' where id = ?",
            expired.delegationId,
        )
        val departed = delegation("떠남")
        workspaceMemberStore.delete(
            requireNotNull(
                workspaceMemberStore.findByWorkspaceIdAndUserId(departed.workspaceId, departed.userId),
            ),
        )

        val disabledWorkspace = fixtures.workspace()
        val admin = fixtures.addMember(disabledWorkspace, name = "관리자", role = WorkspaceMemberRole.ADMIN)
        val disabledMember = fixtures.addMember(disabledWorkspace)
        val disabled = createAgentDelegationService(
            requireNotNull(disabledMember.id),
            requireNotNull(disabledWorkspace.id),
            "꺼짐",
        )
        changeWorkspaceAgentAccessService(requireNotNull(admin.id), requireNotNull(disabledWorkspace.id), false)

        val adminRevokedWorkspace = fixtures.workspace()
        val revokingAdmin = fixtures.addMember(adminRevokedWorkspace, name = "관리자", role = WorkspaceMemberRole.ADMIN)
        val adminRevoked = createAgentDelegationService(
            requireNotNull(fixtures.addMember(adminRevokedWorkspace).id),
            requireNotNull(adminRevokedWorkspace.id),
            "관리자가 끊음",
        )
        revokeWorkspaceAgentDelegationService(
            requireNotNull(revokingAdmin.id),
            requireNotNull(adminRevokedWorkspace.id),
            adminRevoked.delegation.delegationId,
        )

        val responses = listOf(
            null,
            "hm_unknown-token",
            revoked.token,
            expired.token,
            departed.token,
            disabled.token,
            adminRevoked.token,
        ).map { mcp.post("tools/list", token = it) }

        assertThat(responses.map { it.status }).containsOnly(401)
        assertThat(responses.map { it.body }.distinct()).hasSize(1)
    }

    @Test
    fun `OAuth 가 켜져 있으면 401 이 보호 리소스 메타데이터 위치를 알린다`() {
        val response = mcp.post("tools/list", token = null)

        assertThat(response.status).isEqualTo(401)
        assertThat(response.wwwAuthenticate)
            .isEqualTo("Bearer resource_metadata=\"http://localhost:8080/.well-known/oauth-protected-resource/mcp\"")
    }

    @Test
    fun `분당 상한을 넘으면 429 와 다시 시도 시각을 주고 다른 위임은 영향받지 않는다`() {
        val busy = delegation("바쁜 연결")
        val other = delegation("다른 연결")
        repeat(AgentDelegationUsageHandler.LIMIT_PER_WINDOW) {
            assertThat(mcp.post("tools/list", token = busy.token).status).isEqualTo(200)
        }

        val limited = mcp.post("tools/list", token = busy.token)

        assertThat(limited.status).isEqualTo(429)
        assertThat(limited.retryAfter!!.toLong()).isBetween(1, 60)
        assertThat(mcp.post("tools/list", token = other.token).status).isEqualTo(200)
    }

    @Test
    fun `브라우저 Origin 이 실린 요청은 토큰이 맞아도 거절되고 사용으로 세지 않는다`() {
        val created = delegation("노트북")

        val response = mcp.post("tools/list", token = created.token, origin = "https://evil.example")

        assertThat(response.status).isEqualTo(403)
        assertThat(delegationStore.findAllUsages().filter { it.delegationId == created.delegationId }).isEmpty()
        assertThat(lastUsedAndExpiry(created.delegationId)["last_used_at"]).isNull()
    }

    @Test
    fun `상한에 걸린 요청은 사용으로 세지 않아 만료를 미루지 않는다`() {
        val busy = delegation("바쁜 연결")
        repeat(AgentDelegationUsageHandler.LIMIT_PER_WINDOW) { mcp.post("tools/list", token = busy.token) }
        jdbcTemplate.update(
            "update agent_delegations set last_used_at = now() - interval '2 hours', " +
                "expires_at = now() + interval '1 day' where id = ?",
            busy.delegationId,
        )
        val before = lastUsedAndExpiry(busy.delegationId)

        assertThat(mcp.post("tools/list", token = busy.token).status).isEqualTo(429)

        assertThat(lastUsedAndExpiry(busy.delegationId)).isEqualTo(before)
    }

    @Test
    fun `사용 내역에는 도구 이름과 건수만 남고 인자와 결과 본문은 남지 않는다`() {
        val workspace = fixtures.workspace(name = "비밀 프로젝트실")
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        mcp.callTool(created.token, "get_connection", mapOf("질문" to "지난주 결정된 출시일 알려줘"))
        mcp.callTool(created.token, "get_connection")

        val usages = delegationStore.findAllUsages().filter { it.delegationId == created.delegation.delegationId }
        assertThat(usages.map { it.toolName }).containsOnly("get_connection")
        assertThat(usages.map { it.outcome })
            .containsExactlyInAnyOrder(AgentDelegationUsageOutcome.FAILED, AgentDelegationUsageOutcome.SUCCEEDED)
        assertThat(usages.filter { it.outcome == AgentDelegationUsageOutcome.SUCCEEDED }.map { it.resultCount })
            .containsOnly(1)
        val stored = jdbcTemplate.queryForList(
            "select * from agent_delegation_usages where delegation_id = ?",
            created.delegation.delegationId,
        ).flatMap { row -> row.values.map { it.toString() } }
        assertThat(stored).noneMatch { it.contains("출시일") || it.contains("비밀 프로젝트실") || it.contains("노트북") }
    }

    @Test
    fun `HTTP 200 에 실린 JSON-RPC 오류도 실패로 남는다`() {
        val created = delegation("노트북")

        val unknownMethod = mcp.post("nope/nothing", token = created.token)
        val unknownTool = mcp.callTool(created.token, "no_such_tool")

        assertThat(listOf(unknownMethod.status, unknownTool.status)).containsOnly(200)
        val usages = delegationStore.findAllUsages().filter { it.delegationId == created.delegationId }
        assertThat(usages.map { it.outcome }).containsOnly(AgentDelegationUsageOutcome.FAILED)
        assertThat(usages).hasSize(2)
    }

    private fun lastUsedAndExpiry(delegationId: String) = jdbcTemplate.queryForMap(
        "select last_used_at, expires_at from agent_delegations where id = ?",
        delegationId,
    )

    private fun delegation(name: String): CreatedDelegation {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace, name = "다른 멤버")
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), name)
        return CreatedDelegation(created.delegation.delegationId, member.id!!, workspace.id!!, created.token)
    }

    private data class CreatedDelegation(
        val delegationId: String,
        val userId: String,
        val workspaceId: String,
        val token: String,
    )
}
