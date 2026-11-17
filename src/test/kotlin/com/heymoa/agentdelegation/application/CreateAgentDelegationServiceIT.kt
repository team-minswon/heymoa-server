package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.AgentDelegationStore
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager

class CreateAgentDelegationServiceIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val removeWorkspaceMemberService: RemoveWorkspaceMemberService,
    private val delegationStore: AgentDelegationStore,
    private val tokenCodec: AgentTokenCodec,
    private val jdbcTemplate: JdbcTemplate,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `토큰 원문은 응답에만 실리고 저장된 행 어디에도 없다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)

        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        val credential = requireNotNull(delegationStore.findCredentialByTokenDigest(tokenCodec.digest(created.token)))
        assertThat(credential.delegationId).isEqualTo(created.delegation.delegationId)
        assertThat(created.token).startsWith(created.delegation.tokenHint!!)
        val stored = listOf("agent_delegations", "agent_credentials").flatMap { table ->
            jdbcTemplate.queryForList("select * from $table").flatMap { row -> row.values.map { it.toString() } }
        }
        assertThat(stored).noneMatch { it.contains(created.token) }
        assertThat(created.delegation.status).isEqualTo(AgentDelegationStatus.ACTIVE)
        assertThat(created.delegation.workspaceName).isEqualTo(workspace.name)
    }

    @Test
    fun `워크스페이스 멤버가 아니면 위임을 만들 수 없다`() {
        val workspace = fixtures.workspace()
        fixtures.addMember(workspace)
        val outsider = fixtures.user()

        assertThatThrownBy {
            createAgentDelegationService(requireNotNull(outsider.id), requireNotNull(workspace.id), "노트북")
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(delegationStore.findAllDelegations()).noneMatch { it.userId == outsider.id }
    }

    @Test
    fun `외부 에이전트가 꺼진 워크스페이스로는 위임을 만들 수 없고 아무것도 남지 않는다`() {
        val workspace = fixtures.workspace(agentAccessAllowed = false)
        val member = fixtures.addMember(workspace)

        assertThatThrownBy {
            createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        }.isInstanceOf(AgentAccessDisabledException::class.java)
        assertThat(delegationStore.findAllDelegations()).noneMatch { it.userId == member.id }
        assertThat(delegationStore.findAllCredentials()).isEmpty()
    }

    @Test
    fun `멤버가 아니면 꺼진 워크스페이스도 찾을 수 없다`() {
        val workspace = fixtures.workspace(agentAccessAllowed = false)
        val outsider = fixtures.user()

        assertThatThrownBy {
            createAgentDelegationService(requireNotNull(outsider.id), requireNotNull(workspace.id), "노트북")
        }.isInstanceOf(WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `내보내기가 워크스페이스를 잠근 동안 들어온 만들기는 내보낸 뒤에 거절되고 살아 있는 위임이 남지 않는다`() {
        val workspace = fixtures.workspace()
        val workspaceId = requireNotNull(workspace.id)
        val admin = fixtures.addMember(workspace, role = WorkspaceMemberRole.ADMIN)
        val leaver = fixtures.addMember(workspace)
        var rejected: Throwable? = null

        commitBehind(
            transactionManager,
            held = { removeWorkspaceMemberService(workspaceId, requireNotNull(admin.id), requireNotNull(leaver.id)) },
            blocked = {
                rejected = runCatching {
                    createAgentDelegationService(requireNotNull(leaver.id), workspaceId, "노트북")
                }.exceptionOrNull()
            },
        )

        assertThat(rejected).isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(
            delegationStore.findAllDelegations().filter {
                it.workspaceId == workspaceId && it.userId == leaver.id &&
                    it.revokedAt == null
            },
        )
            .isEmpty()
    }
}
