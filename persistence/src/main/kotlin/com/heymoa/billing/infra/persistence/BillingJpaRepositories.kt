package com.heymoa.billing.infra.persistence

import com.heymoa.billing.application.AttemptRef
import com.heymoa.billing.application.RefundRef
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MethodStatus
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.shared.domain.BillingMode
import com.heymoa.shared.domain.BillingProvider
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface SubscriptionJpaRepository : JpaRepository<SubscriptionEntity, String> {
    fun findByWorkspaceId(workspaceId: String): SubscriptionEntity?

    @Query(value = "SELECT EXISTS (SELECT 1 FROM billing_subscriptions)", nativeQuery = true)
    fun existsAnyRoot(): Boolean

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.workspaceId = :workspaceId")
    fun findByWorkspaceIdForUpdate(@Param("workspaceId") workspaceId: String): SubscriptionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): SubscriptionEntity?

    @Query(
        value = """
            SELECT s.id FROM billing_subscriptions s
              LEFT JOIN billing_cycles c ON c.subscription_id = s.id AND c.status = 'OPEN'
             WHERE ((s.status = 'ACTIVE' AND s.current_period_end <= :now AND c.id IS NULL
                     AND (s.cancel_at_period_end OR NOT s.accept_new_grants
                          OR s.policy_version IS DISTINCT FROM :policyVersion
                          OR s.current_period_end < :overdueBefore
                          OR NOT (EXISTS (SELECT 1 FROM billing_payment_attempts a
                                           WHERE a.subscription_id = s.id
                                             AND (a.status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR a.requires_manual_review))
                                  OR EXISTS (SELECT 1 FROM billing_refunds r
                                               JOIN billing_payment_attempts ra ON ra.id = r.payment_attempt_id
                                              WHERE r.subscription_id = s.id AND ra.status <> 'FAILED'
                                                AND (r.status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR r.requires_manual_review)))))
                    OR (s.status = 'ACTIVE' AND s.current_period_end <= :now AND c.id IS NOT NULL
                        AND (s.cancel_at_period_end OR NOT s.accept_new_grants)
                        AND NOT EXISTS (SELECT 1 FROM billing_payment_attempts a
                                         WHERE a.cycle_id = c.id AND (a.status <> 'FAILED' OR a.requires_manual_review)))
                    OR (s.status = 'PAST_DUE' AND s.past_due_ends_at <= :now
                        AND NOT EXISTS (SELECT 1 FROM billing_payment_attempts a
                                         WHERE a.cycle_id = c.id AND (a.status <> 'FAILED' OR a.requires_manual_review)))
                    OR (s.status = 'PAST_DUE' AND s.past_due_ends_at > :now AND s.auto_retry_at <= :now))
             ORDER BY s.current_period_end, s.id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findRenewalDueIds(
        @Param("now") now: Instant,
        @Param("overdueBefore") overdueBefore: Instant,
        @Param("policyVersion") policyVersion: String,
        @Param("limit") limit: Int,
    ): List<String>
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

    @Query(
        "select new com.heymoa.billing.application.AttemptRef(a.subscriptionId, a.cycleId) " +
            "from PaymentAttemptEntity a where a.id = :id",
    )
    fun findRefById(@Param("id") id: String): AttemptRef?

    fun findAllByCycleIdOrderByAttemptNumber(cycleId: String): List<PaymentAttemptEntity>

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(
        value = """
            UPDATE billing_payment_attempts
               SET payment_method_id = :methodId, method_version = :methodVersion, updated_at = now()
             WHERE id = :id AND first_dispatched_at IS NULL AND contract_id = :contractId
        """,
        nativeQuery = true,
    )
    fun rebindUndispatched(
        @Param("id") id: String,
        @Param("contractId") contractId: String,
        @Param("methodId") methodId: String,
        @Param("methodVersion") methodVersion: Long,
    ): Int

    @Query(
        value = """
            SELECT EXISTS (
              SELECT 1 FROM billing_payment_attempts
               WHERE subscription_id = :subscriptionId
                 AND (status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR (:manualReview AND requires_manual_review)))
                OR EXISTS (
              SELECT 1 FROM billing_refunds r
                JOIN billing_payment_attempts ra ON ra.id = r.payment_attempt_id
               WHERE r.subscription_id = :subscriptionId AND ra.status <> 'FAILED'
                 AND (r.status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR (:manualReview AND r.requires_manual_review)))
        """,
        nativeQuery = true,
    )
    fun existsUnsettled(
        @Param("subscriptionId") subscriptionId: String,
        @Param("manualReview") manualReview: Boolean,
    ): Boolean

    @Query(
        value = """
            SELECT a.* FROM billing_payment_attempts a
              JOIN billing_payment_methods m ON m.id = a.payment_method_id
             WHERE m.payer_user_id = :userId AND a.status <> 'PENDING'
             ORDER BY a.created_at DESC, a.id DESC
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findAllByPayerUserId(@Param("userId") userId: String, @Param("limit") limit: Int): List<PaymentAttemptEntity>

    @Query(
        value = """
            SELECT a.* FROM billing_payment_attempts a
             WHERE a.subscription_id = :subscriptionId AND a.status <> 'PENDING'
             ORDER BY a.created_at DESC, a.id DESC
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findAllSentBySubscriptionId(
        @Param("subscriptionId") subscriptionId: String,
        @Param("limit") limit: Int,
    ): List<PaymentAttemptEntity>

    @Query(
        value = """
            SELECT a.id FROM billing_payment_attempts a
             WHERE a.status = 'PENDING' AND a.next_attempt_at <= :now
             ORDER BY a.next_attempt_at, a.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    @Query(
        value = """
            SELECT a.id FROM billing_payment_attempts a
             WHERE ((a.status = 'PROCESSING' AND a.lease_until < :now)
                    OR (a.status = 'UNKNOWN' AND a.next_attempt_at <= :now))
             ORDER BY CASE WHEN a.status = 'PROCESSING' THEN a.lease_until ELSE a.next_attempt_at END, a.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
}

interface RefundJpaRepository : JpaRepository<RefundEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RefundEntity r where r.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): RefundEntity?

    @Query(
        "select new com.heymoa.billing.application.RefundRef(r.subscriptionId, r.paymentAttemptId) " +
            "from RefundEntity r where r.id = :id",
    )
    fun findRefById(@Param("id") id: String): RefundRef?

    fun findByPaymentAttemptIdAndStatusIn(paymentAttemptId: String, statuses: Collection<RefundStatus>): RefundEntity?

    fun findFirstByPaymentAttemptIdOrderByCreatedAtDescIdDesc(paymentAttemptId: String): RefundEntity?

    fun findFirstBySubscriptionIdOrderByCreatedAtDescIdDesc(subscriptionId: String): RefundEntity?

    @Query(
        value = """
            SELECT r.id FROM billing_refunds r
             WHERE r.status = 'PENDING' AND r.next_attempt_at <= :now
             ORDER BY r.next_attempt_at, r.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    @Query(
        value = """
            SELECT r.id FROM billing_refunds r
             WHERE ((r.status = 'PROCESSING' AND r.lease_until < :now)
                    OR (r.status = 'UNKNOWN' AND r.next_attempt_at <= :now))
             ORDER BY r.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
}

interface PaymentMethodJpaRepository : JpaRepository<PaymentMethodEntity, String> {
    fun findBySubscriptionIdAndStatus(subscriptionId: String, status: MethodStatus): PaymentMethodEntity?

    @Query(
        "select coalesce(max(m.methodVersion), 0) from PaymentMethodEntity m where m.subscriptionId = :subscriptionId",
    )
    fun maxMethodVersion(@Param("subscriptionId") subscriptionId: String): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from PaymentMethodEntity m where m.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): PaymentMethodEntity?

    fun findAllBySubscriptionIdOrderByMethodVersion(subscriptionId: String): List<PaymentMethodEntity>

    @Query(
        value = """
            SELECT id FROM billing_payment_methods
             WHERE key_deletion_requested_at IS NOT NULL AND billing_key_ciphertext IS NOT NULL
               AND key_deletion_next_at <= :now AND NOT key_deletion_manual_review
             ORDER BY key_deletion_next_at, id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findKeyDeletionDueIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
}

interface SetupJpaRepository : JpaRepository<SetupEntity, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SetupEntity s where s.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): SetupEntity?

    @Query("select s.subscriptionId from SetupEntity s where s.id = :id")
    fun findSubscriptionIdById(@Param("id") id: String): String?

    fun findBySubscriptionIdAndStatusIn(subscriptionId: String, statuses: Collection<SetupStatus>): SetupEntity?

    @Query(
        value = """
            SELECT id FROM billing_setups
             WHERE status = 'CREATED' AND expires_at <= :now
             ORDER BY expires_at, id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findExpiredBeforeStartIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>

    @Query(
        value = """
            SELECT id FROM billing_setups
             WHERE status = 'ISSUING' AND lease_until <= :now
             ORDER BY lease_until, id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findAbandonedIssuingIds(@Param("now") now: Instant, @Param("limit") limit: Int): List<String>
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
           and g.startsAt <= :at
           and ((g.sourceKind <> com.heymoa.billing.domain.GrantSourceKind.RENEWAL_PENDING and g.endsAt > :at)
                or (g.sourceKind = com.heymoa.billing.domain.GrantSourceKind.RENEWAL_PENDING
                    and exists (select 1 from CycleEntity c
                                 where c.subscriptionId = g.subscriptionId
                                   and c.status = com.heymoa.billing.domain.CycleStatus.OPEN
                                   and concat('RENEWAL_PENDING:', c.id) = g.sourceKey)))
         order by g.startsAt
        """,
    )
    fun findEffective(
        @Param("subscriptionId") subscriptionId: String,
        @Param("at") at: Instant,
    ): List<EntitlementGrantEntity>

    fun findBySourcePaymentAttemptId(sourcePaymentAttemptId: String): EntitlementGrantEntity?

    fun findBySubscriptionIdAndSourceKindAndSourceKey(
        subscriptionId: String,
        sourceKind: GrantSourceKind,
        sourceKey: String,
    ): EntitlementGrantEntity?
}
