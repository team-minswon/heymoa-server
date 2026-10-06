package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.oauth.AgentOAuthTestClient
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.transaction.PlatformTransactionManager
import java.time.Duration
import java.time.Instant

class ResolveAgentDelegationHandlerIT(
    private val createAgentDelegationService: CreateAgentDelegationService,
    private val resolveAgentDelegationHandler: ResolveAgentDelegationHandler,
    private val revokeAgentDelegationService: RevokeAgentDelegationService,
    private val delegationJpaRepository: AgentDelegationJpaRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
    private val transactionManager: PlatformTransactionManager,
    private val fixtures: Fixtures,
    private val oauth: AgentOAuthTestClient,
) : AbstractIntegrationTest() {
    @Test
    fun `살아 있는 위임은 맡긴 사람과 워크스페이스를 돌려주고 판정만으로는 사용으로 세지 않는다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val now = Instant.now()

        val active = requireNotNull(resolveAgentDelegationHandler.resolve(created.token, now))

        assertThat(active.userId).isEqualTo(member.id)
        assertThat(active.workspaceId).isEqualTo(workspace.id)
        assertThat(stored(created.delegation.delegationId).lastUsedAt).isNull()

        assertThat(resolveAgentDelegationHandler.markUsed(active.delegationId, now)).isTrue()

        assertThat(stored(created.delegation.delegationId).lastUsedAt).isNotNull()
    }

    /** 판정은 잠그지 않으므로 판정과 사용 기록 사이에 회수가 끼어들 수 있다. 기록이 잠근 채 다시 봐야 그 요청이 막힌다. */
    @Test
    fun `판정 뒤 회수되면 사용 기록이 거절하고 사용으로 세지 않는다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val active = requireNotNull(resolveAgentDelegationHandler.resolve(created.token, Instant.now()))

        revokeAgentDelegationService(member.id!!, active.delegationId)

        assertThat(resolveAgentDelegationHandler.markUsed(active.delegationId, Instant.now())).isFalse()
        assertThat(stored(active.delegationId).lastUsedAt).isNull()
    }

    @Test
    fun `모르는 토큰은 거절된다`() {
        assertThat(resolveAgentDelegationHandler.resolve("hm_모르는토큰", Instant.now())).isNull()
    }

    @Test
    fun `마지막 사용 뒤 90일이 지나면 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val expiresAt = stored(created.delegation.delegationId).expiresAt

        assertThat(resolveAgentDelegationHandler.resolve(created.token, expiresAt)).isNull()
    }

    @Test
    fun `쓰고 있으면 처음 만료 시각이 지나도 끊기지 않는다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        val firstExpiry = stored(created.delegation.delegationId).expiresAt
        val usedBeforeExpiry = firstExpiry.minus(AgentDelegation.IDLE_EXPIRY.dividedBy(2))
        resolveAgentDelegationHandler.markUsed(created.delegation.delegationId, usedBeforeExpiry)

        assertThat(resolveAgentDelegationHandler.resolve(created.token, firstExpiry.plusSeconds(1))).isNotNull()
    }

    /** 떠나면 리스너가 회수하지만, 회수가 빠져도 그 시점 멤버십으로 다시 막혀야 한다. 멤버 행만 직접 지워 그 경우를 만든다. */
    @Test
    fun `회수가 빠져도 지금 멤버가 아니면 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")
        workspaceMemberJpaRepository.delete(
            requireNotNull(workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(workspace.id!!, member.id!!)),
        )

        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
    }

    /**
     * 사용 기록이 위임을 읽은 뒤 회수가 커밋되고, 그다음 사용 기록이 커밋되면 행 전체가 다시 쓰여 회수가 지워질 수 있다.
     * 기록이 행을 잠근 채 커밋하기 전에 회수를 들이밀어 그 순서를 만든다 — 회수는 기록 뒤에 줄 서야 하고, 끝나면 회수가
     * 남아 있어야 한다.
     */
    @Test
    fun `사용을 기록하는 동안 회수하면 기록 뒤에 회수가 남는다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val created = createAgentDelegationService(requireNotNull(member.id), requireNotNull(workspace.id), "노트북")

        commitBehind(
            transactionManager,
            held = { resolveAgentDelegationHandler.markUsed(created.delegation.delegationId, Instant.now()) },
            blocked = { revokeAgentDelegationService(member.id!!, created.delegation.delegationId) },
        )

        assertThat(stored(created.delegation.delegationId).revokedAt).isNotNull()
        assertThat(resolveAgentDelegationHandler.resolve(created.token, Instant.now())).isNull()
    }

    // ── OAuth access 토큰(APP-886): 찾는 길만 다르고 위임 판정은 개인 토큰과 같다 ──────────────────

    @Test
    fun `OAuth 토큰도 살아 있는 위임의 맡긴 사람과 워크스페이스를 돌려준다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val issued = oauth.issuedAccessToken(requireNotNull(member.id), requireNotNull(workspace.id))

        val active = requireNotNull(resolveAgentDelegationHandler.resolve(issued.token, Instant.now()))

        assertThat(active.delegationId).isEqualTo(issued.delegationId)
        assertThat(active.userId).isEqualTo(member.id)
        assertThat(active.workspaceId).isEqualTo(workspace.id)
    }

    @Test
    fun `OAuth 위임을 회수하면 그 토큰이 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val issued = oauth.issuedAccessToken(requireNotNull(member.id), requireNotNull(workspace.id))

        revokeAgentDelegationService(member.id!!, requireNotNull(issued.delegationId))

        assertThat(resolveAgentDelegationHandler.resolve(issued.token, Instant.now())).isNull()
    }

    /** 위임 만료만 보려고 토큰 수명을 위임 만료보다 길게 잡는다. */
    @Test
    fun `OAuth 위임이 마지막 사용 뒤 90일 지나면 그 토큰이 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val issued = oauth.issuedAccessToken(
            requireNotNull(member.id),
            requireNotNull(workspace.id),
            tokenExpiresAt = Instant.now().plus(AgentDelegation.IDLE_EXPIRY).plus(Duration.ofDays(10)),
        )
        val expiresAt = stored(requireNotNull(issued.delegationId)).expiresAt

        assertThat(resolveAgentDelegationHandler.resolve(issued.token, expiresAt.minusSeconds(1))).isNotNull()
        assertThat(resolveAgentDelegationHandler.resolve(issued.token, expiresAt)).isNull()
    }

    @Test
    fun `OAuth 위임을 맡긴 사람이 지금 멤버가 아니면 그 토큰이 거절된다`() {
        val workspace = fixtures.workspace()
        val member = fixtures.addMember(workspace)
        val issued = oauth.issuedAccessToken(requireNotNull(member.id), requireNotNull(workspace.id))
        workspaceMemberJpaRepository.delete(
            requireNotNull(workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(workspace.id!!, member.id!!)),
        )

        assertThat(resolveAgentDelegationHandler.resolve(issued.token, Instant.now())).isNull()
    }

    @Test
    fun `만료되거나 무효로 표시된 access 토큰과 위임 없는 인가 기록의 토큰은 거절된다`() {
        val workspace = fixtures.workspace()
        val userId = requireNotNull(fixtures.addMember(workspace).id)
        val workspaceId = requireNotNull(workspace.id)
        val expired = oauth.issuedAccessToken(userId, workspaceId, tokenExpiresAt = Instant.now().minusSeconds(1))
        val invalidated = oauth.issuedAccessToken(userId, workspaceId, invalidated = true)
        val orphan = oauth.issuedAccessToken(userId, workspaceId, withCredential = false)

        assertThat(resolveAgentDelegationHandler.resolve(expired.token, Instant.now())).isNull()
        assertThat(resolveAgentDelegationHandler.resolve(invalidated.token, Instant.now())).isNull()
        assertThat(resolveAgentDelegationHandler.resolve(orphan.token, Instant.now())).isNull()
        assertThat(resolveAgentDelegationHandler.resolve("hmo_모르는토큰", Instant.now())).isNull()
    }

    private fun stored(delegationId: String) = requireNotNull(delegationJpaRepository.findByIdOrNull(delegationId))
}
