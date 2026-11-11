package com.heymoa.billing.infra.persistence

import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SubscriptionJpaRepository : JpaRepository<SubscriptionEntity, String> {
    fun findByWorkspaceId(workspaceId: String): SubscriptionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.workspaceId = :workspaceId")
    fun findByWorkspaceIdForUpdate(@Param("workspaceId") workspaceId: String): SubscriptionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): SubscriptionEntity?
}

interface ContractJpaRepository : JpaRepository<ContractEntity, String>

interface CycleJpaRepository : JpaRepository<CycleEntity, String> {
    fun findBySubscriptionIdAndStatus(subscriptionId: String, status: CycleStatus): CycleEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from CycleEntity c where c.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): CycleEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """
        select c from CycleEntity c
         where c.subscriptionId = :subscriptionId and c.status = com.heymoa.billing.domain.CycleStatus.OPEN
        """,
    )
    fun findOpenBySubscriptionIdForUpdate(@Param("subscriptionId") subscriptionId: String): CycleEntity?
}

interface PaymentAttemptJpaRepository : JpaRepository<PaymentAttemptEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from PaymentAttemptEntity a where a.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): PaymentAttemptEntity?

    fun findAllByCycleIdOrderByAttemptNumber(cycleId: String): List<PaymentAttemptEntity>

    @Query(
        value = """
            SELECT EXISTS (
              SELECT 1 FROM billing_payment_attempts
               WHERE subscription_id = :subscriptionId
                 AND (status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review))
        """,
        nativeQuery = true,
    )
    fun existsUnsettled(@Param("subscriptionId") subscriptionId: String): Boolean

    /** **`SKIP LOCKED` 가 있어야** 두 작업자가 같은 시도를 안 집는다. 집힌 행은 다른 작업자에게 안 보이고 건너뛴다. */
    @Query(
        value = """
            SELECT id FROM billing_payment_attempts
             WHERE status = 'PENDING' AND next_attempt_at <= :now
             ORDER BY next_attempt_at, id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    /**
     * 리스가 지난 PROCESSING 은 그 작업자가 죽었거나 늦은 것이고, UNKNOWN 은 조회할 때가 된 것이다. 둘 다 **조회로** 확정한다 —
     * 다시 보낼지는 재전송 기한이 정한다. 리스 만료는 실패 확정이 아니다.
     */
    @Query(
        value = """
            SELECT id FROM billing_payment_attempts
             WHERE (status = 'PROCESSING' AND lease_until < :now)
                OR (status = 'UNKNOWN' AND next_attempt_at <= :now)
             ORDER BY id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
}

interface PaymentMethodJpaRepository : JpaRepository<PaymentMethodEntity, String> {
    fun findBySubscriptionIdAndStatus(subscriptionId: String, status: MethodStatus): PaymentMethodEntity?

    fun findByProviderAndModeAndMerchantIdAndBillingKeyFingerprint(
        provider: BillingProvider,
        mode: BillingMode,
        merchantId: String,
        billingKeyFingerprint: ByteArray,
    ): PaymentMethodEntity?

    @Query(
        "select coalesce(max(m.methodVersion), 0) from PaymentMethodEntity m where m.subscriptionId = :subscriptionId",
    )
    fun maxMethodVersion(@Param("subscriptionId") subscriptionId: String): Long
}

interface SetupJpaRepository : JpaRepository<SetupEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SetupEntity s where s.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): SetupEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SetupEntity s where s.stateDigest = :stateDigest")
    fun findByStateDigestForUpdate(@Param("stateDigest") stateDigest: ByteArray): SetupEntity?

    fun findBySubscriptionIdAndStatusIn(subscriptionId: String, statuses: Collection<SetupStatus>): SetupEntity?

    @Query(
        value = """
            SELECT id FROM billing_setups
             WHERE status = 'ISSUING' AND lease_until IS NULL AND next_attempt_at <= :now
             ORDER BY next_attempt_at, id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    /** ISSUE_UNKNOWN 은 집어도 상태가 그대로라 리스로 두 번 집지 않게 막는다. */
    @Query(
        value = """
            SELECT id FROM billing_setups
             WHERE (status = 'ISSUING' AND lease_until < :now)
                OR (status = 'ISSUE_UNKNOWN' AND next_attempt_at <= :now
                    AND (lease_until IS NULL OR lease_until < :now))
             ORDER BY id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    @Query(
        value = """
            SELECT id FROM billing_setups
             WHERE status IN ('CREATED', 'AUTHORIZED') AND expires_at <= :now
             ORDER BY expires_at, id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findExpiredBeforeStartIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
}

interface BillingCommandJpaRepository : JpaRepository<BillingCommandEntity, String> {
    fun findByActorUserIdAndSubscriptionIdAndOperationAndRequestKey(
        actorUserId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
    ): BillingCommandEntity?
}

interface EntitlementGrantJpaRepository : JpaRepository<EntitlementGrantEntity, String> {
    @Query(
        """
        select g from EntitlementGrantEntity g
         where g.subscriptionId = :subscriptionId
           and g.status = com.heymoa.billing.domain.GrantStatus.ACTIVE
           and g.startsAt <= :at and (g.endsAt is null or g.endsAt > :at)
         order by g.startsAt
        """,
    )
    fun findEffective(
        @Param("subscriptionId") subscriptionId: String,
        @Param("at") at: Instant,
    ): List<EntitlementGrantEntity>

    fun findBySourcePaymentAttemptId(sourcePaymentAttemptId: String): EntitlementGrantEntity?
}
