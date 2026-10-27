package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentCredentialRepository
import com.heymoa.agentdelegation.application.AgentDelegationRepository
import com.heymoa.agentdelegation.application.AgentDelegationUsageRepository
import com.heymoa.agentdelegation.application.AgentOAuthRegistrationAttemptRepository
import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.agentdelegation.domain.AgentOAuthRegistrationAttempt
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 도메인 모델과 엔티티를 가른 뒤(APP-999)의 저장 동작이다. 모델은 영속 컨텍스트에 붙어 있지 않아 바꾼 값은 `save` 해야 반영된다.
 */
class AgentDelegationRepositoryIT(
    private val delegations: AgentDelegationRepository,
    private val credentials: AgentCredentialRepository,
    private val usages: AgentDelegationUsageRepository,
    private val attempts: AgentOAuthRegistrationAttemptRepository,
    private val fixtures: Fixtures,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)
    private val now = Instant.now().truncatedTo(ChronoUnit.MICROS)

    private fun newDelegation(): AgentDelegation {
        val f = fixtures.memberWithNote()
        return delegations.save(
            AgentDelegation.create(f.userId, f.workspaceId, "노트북 Claude", now, AgentCredentialKind.PERSONAL_TOKEN),
        )
    }

    @Test
    fun `위임을 저장하면 식별자와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val f = fixtures.memberWithNote()
        val unsaved = AgentDelegation.create(
            f.userId,
            f.workspaceId,
            "노트북 Claude",
            now,
            AgentCredentialKind.PERSONAL_TOKEN,
        )

        val saved = delegations.save(unsaved)

        assertThat(unsaved.id).isNull()
        assertThat(unsaved.createdAt).isEqualTo(Instant.EPOCH)
        assertThat(saved.id).hasSize(13)
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
        assertThat(saved.expiresAt).isEqualTo(unsaved.expiresAt)
    }

    @Test
    fun `할 일 변경 허용은 만들 때 저장되고 회수해 다시 저장해도 그대로다`() {
        val f = fixtures.memberWithNote()
        val saved = delegations.save(
            AgentDelegation.create(
                f.userId,
                f.workspaceId,
                "노트북 Claude",
                now,
                AgentCredentialKind.PERSONAL_TOKEN,
                allowsTaskChanges = true,
            ),
        )

        saved.revoke(AgentDelegationRevokeReason.USER, now)
        delegations.save(saved)

        assertThat(requireNotNull(delegations.findById(requireNotNull(saved.id))).allowsTaskChanges).isTrue()
    }

    @Test
    fun `회수는 저장해야 반영되고 이미 회수된 위임의 처음 사유는 그대로다`() {
        val delegationId = requireNotNull(newDelegation().id)
        val delegation = requireNotNull(delegations.findById(delegationId))

        delegation.revoke(AgentDelegationRevokeReason.USER, now)
        assertThat(requireNotNull(delegations.findById(delegationId)).revokedAt).isNull()

        delegations.save(delegation)
        val revoked = requireNotNull(delegations.findById(delegationId))
        assertThat(revoked.revokedAt).isEqualTo(delegation.revokedAt)
        assertThat(revoked.revokeReason).isEqualTo(AgentDelegationRevokeReason.USER)

        revoked.revoke(AgentDelegationRevokeReason.MEMBERSHIP_ENDED, now.plusSeconds(5))
        delegations.save(revoked)
        assertThat(requireNotNull(delegations.findById(delegationId)).revokeReason)
            .isEqualTo(AgentDelegationRevokeReason.USER)
    }

    @Test
    fun `사용 기록은 만료를 뒤로 밀고 저장해야 반영된다`() {
        val delegationId = requireNotNull(newDelegation().id)
        val used = now.plus(Duration.ofDays(1))

        tx.executeWithoutResult {
            val delegation = requireNotNull(delegations.findByIdForUpdate(delegationId))
            delegation.touch(used)
            delegations.save(delegation)
        }

        val stored = requireNotNull(delegations.findById(delegationId))
        assertThat(stored.lastUsedAt).isEqualTo(used)
        assertThat(stored.expiresAt).isEqualTo(used.plus(AgentDelegation.IDLE_EXPIRY))
    }

    @Test
    fun `자격은 종류별 열을 되읽고 다시 저장할 길이 없다`() {
        val delegationId = requireNotNull(newDelegation().id)

        val personal = credentials.save(AgentCredential.personalToken(delegationId, "digest-1", "hm_ab"))

        assertThat(personal.id).hasSize(13)
        val found = requireNotNull(credentials.findByTokenDigest("digest-1"))
        assertThat(found.kind).isEqualTo(AgentCredentialKind.PERSONAL_TOKEN)
        assertThat(found.tokenHint).isEqualTo("hm_ab")
        assertThat(found.oauthAuthorizationId).isNull()
    }

    @Test
    fun `사용 내역은 창 안의 개수와 가장 오래된 것을 센다`() {
        val delegationId = requireNotNull(newDelegation().id)
        val since = now.minusSeconds(60)
        usages.save(
            AgentDelegationUsage(
                delegationId,
                "list_meetings",
                AgentDelegationUsageOutcome.SUCCEEDED,
                3,
                12,
                now.minusSeconds(30),
            ),
        )
        val newer = usages.save(
            AgentDelegationUsage(delegationId, null, AgentDelegationUsageOutcome.FAILED, null, 5, now),
        )

        assertThat(newer.id).hasSize(13)
        assertThat(usages.countSince(delegationId, since)).isEqualTo(2)
        assertThat(requireNotNull(usages.findOldestSince(delegationId, since)).toolName).isEqualTo("list_meetings")
    }

    @Test
    fun `등록 시도는 아이피별 개수를 세고 기준 시각 전 것만 지운다`() {
        val ip = "203.0.113." + (1..250).random()
        attempts.save(AgentOAuthRegistrationAttempt(ip, now.minus(Duration.ofDays(2))))
        attempts.save(AgentOAuthRegistrationAttempt(ip, now))
        val since = now.minus(Duration.ofHours(1))

        assertThat(attempts.countSince(since, ip)).isEqualTo(1)
        assertThat(tx.execute { attempts.deleteBefore(since) }).isGreaterThanOrEqualTo(1)
        assertThat(attempts.countSince(now.minus(Duration.ofDays(3)), ip)).isEqualTo(1)
    }
}
