package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.AttemptRef
import com.heymoa.billing.application.BillingCommandRepository
import com.heymoa.billing.application.ContractRepository
import com.heymoa.billing.application.CycleRepository
import com.heymoa.billing.application.EntitlementGrantRepository
import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.PaymentMethodRepository
import com.heymoa.billing.application.RefundRef
import com.heymoa.billing.application.RefundRepository
import com.heymoa.billing.application.SetupRepository
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.Subscription
import jakarta.persistence.EntityManager
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/*
 * 결제 저장소 구현. `save` 는 모두 그 자리에서 flush 한다(`BillingRepositories.kt` 의 공통 규약).
 * id 가 있으면 저장된 행을 읽어 바뀔 수 있는 열만 반영한다 — 불변 열은 엔티티에서 `updatable = false` 다.
 */

/**
 * 잠근 뒤의 DB 상태로 맞춘다. 같은 영속성 컨텍스트가 그 행을 이미 관리 중이면 Hibernate 는 잠금 질의의 결과로 엔티티를 갱신하지 않고
 * 잠그기 전 인스턴스를 그대로 돌려준다 — 잠금을 기다리는 사이 커밋된 상태(SUCCEEDED·ISSUED)를 낡은 값으로 덮게 된다. 행은 이미
 * 잠겼으니 다시 읽는 것만 한다. 질의가 둘이 되지만 결제 결과 TX 에서만 쓰는 경로다.
 */
private fun <E : Any> EntityManager.lockedFresh(entity: E?): E? = entity?.also(::refresh)

/**
 * 집행 목록이 비면 `IN ()` 이 되지 않게 어떤 공간 id(13자 TSID)와도 같지 않은 값 하나를 넣는다.
 * shortcut: 목록이 커지면(수천) 배열 인자(`= ANY(?)`)로 바꾼다.
 */
private fun Set<String>.orNone(): Set<String> = ifEmpty { setOf("") }

/** id 가 없으면 새 행, 있으면 저장된 행에 [reflect] 로 반영하고 flush 한다. 이 파일의 저장소가 같은 모양을 쓴다. */
private inline fun <E : Any> JpaRepository<E, String>.upsert(id: String?, create: () -> E, reflect: (E) -> Unit): E {
    val entity = id?.let { requireNotNull(findByIdOrNull(it)) { "저장된 행이 없습니다: id=$it" }.also(reflect) } ?: create()
    return saveAndFlush(entity)
}

@Repository
class SubscriptionRepositoryImpl(private val jpa: SubscriptionJpaRepository, private val em: EntityManager) :
    SubscriptionRepository {
    override fun save(subscription: Subscription): Subscription =
        jpa.upsert(subscription.id, { SubscriptionEntity.from(subscription) }, { it.reflect(subscription) }).toDomain()

    override fun findById(id: String): Subscription? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findByWorkspaceId(workspaceId: String): Subscription? = jpa.findByWorkspaceId(workspaceId)?.toDomain()

    override fun findByWorkspaceIdForUpdate(workspaceId: String): Subscription? =
        em.lockedFresh(jpa.findByWorkspaceIdForUpdate(workspaceId))?.toDomain()

    override fun findByIdForUpdate(id: String): Subscription? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findRenewalDueIds(
        now: Instant,
        pastDueCutoff: Instant,
        policyVersion: String,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<String> = jpa.findRenewalDueIds(now, pastDueCutoff, policyVersion, limit, enforcedWorkspaceIds.orNone())
}

@Repository
class ContractRepositoryImpl(private val jpa: ContractJpaRepository) : ContractRepository {
    override fun save(contract: Contract): Contract =
        jpa.upsert(contract.id, { ContractEntity.from(contract) }, { it.reflect(contract) }).toDomain()

    override fun findById(id: String): Contract? = jpa.findByIdOrNull(id)?.toDomain()
}

@Repository
class CycleRepositoryImpl(private val jpa: CycleJpaRepository, private val em: EntityManager) : CycleRepository {
    override fun save(cycle: Cycle): Cycle =
        jpa.upsert(cycle.id, { CycleEntity.from(cycle) }, { it.reflect(cycle) }).toDomain()

    override fun findById(id: String): Cycle? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): Cycle? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findOpenBySubscriptionId(subscriptionId: String): Cycle? =
        jpa.findBySubscriptionIdAndStatus(subscriptionId, CycleStatus.OPEN)?.toDomain()

    override fun findOpenBySubscriptionIdForUpdate(subscriptionId: String): Cycle? =
        em.lockedFresh(jpa.findOpenBySubscriptionIdForUpdate(subscriptionId))?.toDomain()
}

@Repository
class PaymentAttemptRepositoryImpl(private val jpa: PaymentAttemptJpaRepository, private val em: EntityManager) :
    PaymentAttemptRepository {
    override fun save(attempt: PaymentAttempt): PaymentAttempt =
        jpa.upsert(attempt.id, { PaymentAttemptEntity.from(attempt) }, { it.reflect(attempt) }).toDomain()

    override fun findById(id: String): PaymentAttempt? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findRefById(id: String): AttemptRef? = jpa.findRefById(id)

    override fun findByIdForUpdate(id: String): PaymentAttempt? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findAllByCycleId(cycleId: String): List<PaymentAttempt> =
        jpa.findAllByCycleIdOrderByAttemptNumber(cycleId).map { it.toDomain() }

    override fun existsUnsettledBySubscriptionId(subscriptionId: String): Boolean = jpa.existsUnsettled(subscriptionId)

    override fun rebindUndispatched(attempt: PaymentAttempt, method: PaymentMethod): PaymentAttempt {
        val id = requireNotNull(attempt.id)
        val updated = jpa.rebindUndispatched(
            id,
            attempt.contractId,
            requireNotNull(method.id),
            method.methodVersion,
            method.providerCustomerKey,
        )
        check(updated == 1) { "보낸 적 있거나 계약이 다른 시도는 다시 묶을 수 없습니다: attemptId=$id" }
        return requireNotNull(jpa.findByIdOrNull(id)).toDomain()
    }

    override fun findAllByPayerUserId(userId: String, limit: Int): List<PaymentAttempt> =
        jpa.findAllByPayerUserId(userId, limit).map { it.toDomain() }

    @Transactional
    override fun claimDue(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<PaymentAttempt> = claim(jpa.lockDueIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    @Transactional
    override fun claimRecoverable(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<PaymentAttempt> = claim(jpa.lockRecoverableIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    // 집은 행은 이미 이 TX 가 잠갔다. 모델의 전이로 세대·리스를 바꾸고 곧바로 반영한다
    private fun claim(ids: List<String>, leaseUntil: Instant): List<PaymentAttempt> = jpa.findAllById(ids)
        .sortedBy { ids.indexOf(it.id) }
        .map { entity ->
            val attempt = entity.toDomain().apply { claim(leaseUntil) }
            entity.reflect(attempt)
            jpa.saveAndFlush(entity).toDomain()
        }
}

@Repository
class RefundRepositoryImpl(private val jpa: RefundJpaRepository, private val em: EntityManager) : RefundRepository {
    override fun save(refund: Refund): Refund =
        jpa.upsert(refund.id, { RefundEntity.from(refund) }, { it.reflect(refund) }).toDomain()

    override fun findById(id: String): Refund? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findRefById(id: String): RefundRef? = jpa.findRefById(id)

    override fun findByIdForUpdate(id: String): Refund? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findEffectSlotByAttemptId(attemptId: String): Refund? =
        jpa.findByPaymentAttemptIdAndStatusIn(attemptId, EFFECT_SLOT)?.toDomain()

    override fun findLatestByAttemptId(attemptId: String): Refund? =
        jpa.findFirstByPaymentAttemptIdOrderByCreatedAtDescIdDesc(attemptId)?.toDomain()

    override fun findLatestBySubscriptionId(subscriptionId: String): Refund? =
        jpa.findFirstBySubscriptionIdOrderByCreatedAtDescIdDesc(subscriptionId)?.toDomain()

    @Transactional
    override fun claimDue(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<Refund> = claim(jpa.lockDueIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    @Transactional
    override fun claimRecoverable(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<Refund> = claim(jpa.lockRecoverableIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    private fun claim(ids: List<String>, leaseUntil: Instant): List<Refund> = jpa.findAllById(ids)
        .sortedBy { ids.indexOf(it.id) }
        .map { entity ->
            val refund = entity.toDomain().apply { claim(leaseUntil) }
            entity.reflect(refund)
            jpa.saveAndFlush(entity).toDomain()
        }

    private companion object {
        val EFFECT_SLOT = RefundStatus.entries.filter { it.holdsEffectSlot }
    }
}

@Repository
class PaymentMethodRepositoryImpl(private val jpa: PaymentMethodJpaRepository, private val em: EntityManager) :
    PaymentMethodRepository {
    override fun save(method: PaymentMethod): PaymentMethod =
        jpa.upsert(method.id, { PaymentMethodEntity.from(method) }, { it.reflect(method) }).toDomain()

    override fun findById(id: String): PaymentMethod? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findActiveBySubscriptionId(subscriptionId: String): PaymentMethod? =
        jpa.findBySubscriptionIdAndStatus(subscriptionId, MethodStatus.ACTIVE)?.toDomain()

    override fun findByScopeAndFingerprint(scope: ProviderScope, fingerprint: ByteArray): PaymentMethod? =
        jpa.findByProviderAndModeAndMerchantIdAndBillingKeyFingerprint(
            scope.provider,
            scope.mode,
            scope.merchantId,
            fingerprint,
        )
            ?.toDomain()

    override fun maxMethodVersion(subscriptionId: String): Long = jpa.maxMethodVersion(subscriptionId)

    override fun findByIdForUpdate(id: String): PaymentMethod? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findAllBySubscriptionId(subscriptionId: String): List<PaymentMethod> =
        jpa.findAllBySubscriptionIdOrderByMethodVersion(subscriptionId).map { it.toDomain() }

    override fun findKeyDeletionDueIds(now: Instant, limit: Int): List<String> = jpa.findKeyDeletionDueIds(now, limit)
}

@Repository
class SetupRepositoryImpl(private val jpa: SetupJpaRepository, private val em: EntityManager) : SetupRepository {
    override fun save(setup: Setup): Setup =
        jpa.upsert(setup.id, { SetupEntity.from(setup) }, { it.reflect(setup) }).toDomain()

    override fun findById(id: String): Setup? = jpa.findByIdOrNull(id)?.toDomain()

    override fun findSubscriptionIdById(id: String): String? = jpa.findSubscriptionIdById(id)

    override fun findByIdForUpdate(id: String): Setup? = em.lockedFresh(jpa.findByIdForUpdate(id))?.toDomain()

    override fun findByStateDigestForUpdate(stateDigest: ByteArray): Setup? =
        em.lockedFresh(jpa.findByStateDigestForUpdate(stateDigest))?.toDomain()

    override fun findInProgressBySubscriptionId(subscriptionId: String): Setup? =
        jpa.findBySubscriptionIdAndStatusIn(subscriptionId, SetupStatus.IN_PROGRESS)?.toDomain()

    @Transactional
    override fun claimDue(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<Setup> = claim(jpa.lockDueIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    @Transactional
    override fun claimRecoverable(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<Setup> = claim(jpa.lockRecoverableIds(now, limit, enforcedWorkspaceIds.orNone()), leaseUntil)

    override fun findExpiredBeforeStartIds(now: Instant, limit: Int): List<String> =
        jpa.findExpiredBeforeStartIds(now, limit)

    private fun claim(ids: List<String>, leaseUntil: Instant): List<Setup> = jpa.findAllById(ids)
        .sortedBy { ids.indexOf(it.id) }
        .map { entity ->
            val setup = entity.toDomain().apply { claim(leaseUntil) }
            entity.reflect(setup)
            jpa.saveAndFlush(entity).toDomain()
        }
}

@Repository
class BillingCommandRepositoryImpl(private val jpa: BillingCommandJpaRepository) : BillingCommandRepository {
    override fun save(command: BillingCommand): BillingCommand =
        jpa.upsert(command.id, { BillingCommandEntity.from(command) }, { it.reflect(command) }).toDomain()

    override fun find(
        actorUserId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
    ): BillingCommand? = jpa.findByActorUserIdAndSubscriptionIdAndOperationAndRequestKey(
        actorUserId,
        subscriptionId,
        operation,
        requestKey,
    )?.toDomain()
}

@Repository
class EntitlementGrantRepositoryImpl(private val jpa: EntitlementGrantJpaRepository) : EntitlementGrantRepository {
    override fun save(grant: EntitlementGrant): EntitlementGrant =
        jpa.upsert(grant.id, { EntitlementGrantEntity.from(grant) }, { it.reflect(grant) }).toDomain()

    override fun findEffective(subscriptionId: String, at: Instant): List<EntitlementGrant> =
        jpa.findEffective(subscriptionId, at).map { it.toDomain() }

    override fun findBySourcePaymentAttemptId(attemptId: String): EntitlementGrant? =
        jpa.findBySourcePaymentAttemptId(attemptId)?.toDomain()

    override fun findBySource(
        subscriptionId: String,
        sourceKind: GrantSourceKind,
        sourceKey: String,
    ): EntitlementGrant? =
        jpa.findBySubscriptionIdAndSourceKindAndSourceKey(subscriptionId, sourceKind, sourceKey)?.toDomain()
}
