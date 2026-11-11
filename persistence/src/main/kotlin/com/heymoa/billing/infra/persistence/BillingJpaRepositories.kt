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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.workspaceId = :workspaceId")
    fun findByWorkspaceIdForUpdate(@Param("workspaceId") workspaceId: String): SubscriptionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SubscriptionEntity s where s.id = :id")
    fun findByIdForUpdate(@Param("id") id: String): SubscriptionEntity?

    /**
     * `RenewSubscriptionHandler.renew` 가 **진전시킬 수 있는 행만** 돌려준다 — 무효과로 끝날 행이 앞자리를 차지하면 뒤 root 가 영영 안 잡힌다
     * (codex 4회차 3번). ACTIVE 는 OPEN cycle 이 없고, 끝낼 까닭(해지 예약·청구 중단·상품 버전 변경)이 있거나 미정산 거래가 없을 때다.
     * OPEN cycle 이 있어도 해지 예약·청구 중단이고 그 cycle 의 시도가 모두 확정 실패(수동 확인 없음)면 넣는다 — 닫아 기간 끝 종료로 보낼 행이다.
     * PAST_DUE 는 유예가 끝났고(그 cycle 의 GRACE 지급 끝, 지급이 없으면 [pastDueCutoff]) OPEN cycle 에 확정 실패가 아닌 시도·수동 확인이 없을 때다. 조건을 바꾸면 handler 의 판단과 함께 바꾼다.
     */
    @Query(
        value = """
            SELECT s.id FROM billing_subscriptions s
              LEFT JOIN billing_cycles c ON c.subscription_id = s.id AND c.status = 'OPEN'
              LEFT JOIN billing_entitlement_grants g
                ON g.subscription_id = s.id AND g.source_kind = 'GRACE' AND g.source_key = 'GRACE:' || c.id
             WHERE s.workspace_id IN (:enforced)
               AND ((s.status = 'ACTIVE' AND s.current_period_end <= :now AND c.id IS NULL
                     AND (s.cancel_at_period_end OR NOT s.accept_new_grants
                          OR s.policy_version IS DISTINCT FROM :policyVersion
                          OR NOT (EXISTS (SELECT 1 FROM billing_payment_attempts a
                                           WHERE a.subscription_id = s.id
                                             AND (a.status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR a.requires_manual_review))
                                  OR EXISTS (SELECT 1 FROM billing_refunds r
                                              WHERE r.subscription_id = s.id
                                                AND (r.status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR r.requires_manual_review)))))
                    OR (s.status = 'ACTIVE' AND s.current_period_end <= :now AND c.id IS NOT NULL
                        AND (s.cancel_at_period_end OR NOT s.accept_new_grants)
                        AND NOT EXISTS (SELECT 1 FROM billing_payment_attempts a
                                         WHERE a.cycle_id = c.id AND (a.status <> 'FAILED' OR a.requires_manual_review)))
                    OR (s.status = 'PAST_DUE'
                        AND CASE WHEN g.id IS NULL THEN s.current_period_end <= :pastDueCutoff ELSE g.ends_at <= :now END
                        AND NOT EXISTS (SELECT 1 FROM billing_payment_attempts a
                                         WHERE a.cycle_id = c.id AND (a.status <> 'FAILED' OR a.requires_manual_review))))
             ORDER BY s.current_period_end, s.id
             LIMIT :limit
        """,
        nativeQuery = true,
    )
    fun findRenewalDueIds(
        @Param("now") now: Instant,
        @Param("pastDueCutoff") pastDueCutoff: Instant,
        @Param("policyVersion") policyVersion: String,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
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
               SET payment_method_id = :methodId, method_version = :methodVersion,
                   provider_customer_key = :customerKey, updated_at = now()
             WHERE id = :id AND first_dispatched_at IS NULL AND contract_id = :contractId
        """,
        nativeQuery = true,
    )
    fun rebindUndispatched(
        @Param("id") id: String,
        @Param("contractId") contractId: String,
        @Param("methodId") methodId: String,
        @Param("methodVersion") methodVersion: Long,
        @Param("customerKey") customerKey: String?,
    ): Int

    @Query(
        value = """
            SELECT EXISTS (
              SELECT 1 FROM billing_payment_attempts
               WHERE subscription_id = :subscriptionId
                 AND (status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review))
                OR EXISTS (
              SELECT 1 FROM billing_refunds
               WHERE subscription_id = :subscriptionId
                 AND (status IN ('PENDING', 'PROCESSING', 'UNKNOWN') OR requires_manual_review))
        """,
        nativeQuery = true,
    )
    fun existsUnsettled(@Param("subscriptionId") subscriptionId: String): Boolean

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

    /**
     * **`SKIP LOCKED` 가 있어야** 두 작업자가 같은 시도를 안 집는다. 집힌 행은 다른 작업자에게 안 보이고 건너뛴다.
     * 집행 밖 공간은 `EXISTS` 로 거른다 — 조인하면 `FOR UPDATE` 가 root 행까지 잠가 결과 TX 와 엉킨다.
     */
    @Query(
        value = """
            SELECT a.id FROM billing_payment_attempts a
             WHERE a.status = 'PENDING' AND a.next_attempt_at <= :now
               AND EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = a.subscription_id AND s.workspace_id IN (:enforced))
             ORDER BY a.next_attempt_at, a.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>

    /**
     * 리스가 지난 PROCESSING 은 그 작업자가 죽었거나 늦은 것이고, UNKNOWN 은 조회할 때가 된 것이다. 둘 다 **조회로** 확정한다 —
     * 다시 보낼지는 재전송 기한이 정한다. 리스 만료는 실패 확정이 아니다.
     */
    @Query(
        value = """
            SELECT a.id FROM billing_payment_attempts a
             WHERE ((a.status = 'PROCESSING' AND a.lease_until < :now)
                    OR (a.status = 'UNKNOWN' AND a.next_attempt_at <= :now))
               AND (a.first_dispatched_at IS NOT NULL OR EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = a.subscription_id AND s.workspace_id IN (:enforced)))
             ORDER BY a.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>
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

    /**
     * 승인 시도의 `lockDueIds` 와 같다. 다만 **COMPENSATION 은 집행 목록과 무관하게** 집는다 — 이미 받은 돈을 돌려주는 일이라 집행에서
     * 빠졌다고 보류하지 않는다.
     */
    @Query(
        value = """
            SELECT r.id FROM billing_refunds r
             WHERE r.status = 'PENDING' AND r.next_attempt_at <= :now
               AND (r.origin = 'COMPENSATION'
                    OR EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = r.subscription_id AND s.workspace_id IN (:enforced)))
             ORDER BY r.next_attempt_at, r.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>

    /**
     * 리스가 지난 PROCESSING·예정 시각이 된 UNKNOWN 에 더해 **예정 시각이 된 PENDING COMPENSATION** 도 집는다. 집행 목록이 비면 실행 tick 이
     * SQL 없이 쉬므로, 돈을 돌려주는 일은 복구 tick 이 이어 간다(두 tick 이 겹쳐도 SKIP LOCKED·claim 세대가 한 번만 보낸다).
     */
    @Query(
        value = """
            SELECT r.id FROM billing_refunds r
             WHERE ((r.status = 'PROCESSING' AND r.lease_until < :now)
                    OR (r.status = 'UNKNOWN' AND r.next_attempt_at <= :now)
                    OR (r.status = 'PENDING' AND r.origin = 'COMPENSATION' AND r.next_attempt_at <= :now))
               AND (r.first_dispatched_at IS NOT NULL OR r.origin = 'COMPENSATION'
                    OR EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = r.subscription_id AND s.workspace_id IN (:enforced)))
             ORDER BY r.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>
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

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from SetupEntity s where s.stateDigest = :stateDigest")
    fun findByStateDigestForUpdate(@Param("stateDigest") stateDigest: ByteArray): SetupEntity?

    fun findBySubscriptionIdAndStatusIn(subscriptionId: String, statuses: Collection<SetupStatus>): SetupEntity?

    @Query(
        value = """
            SELECT u.id FROM billing_setups u
             WHERE u.status = 'ISSUING' AND u.lease_until IS NULL AND u.next_attempt_at <= :now
               AND EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = u.subscription_id AND s.workspace_id IN (:enforced))
             ORDER BY u.next_attempt_at, u.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockDueIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>

    /** ISSUE_UNKNOWN 은 집어도 상태가 그대로라 리스로 두 번 집지 않게 막는다. */
    @Query(
        value = """
            SELECT u.id FROM billing_setups u
             WHERE ((u.status = 'ISSUING' AND u.lease_until < :now)
                    OR (u.status = 'ISSUE_UNKNOWN' AND u.next_attempt_at <= :now
                        AND (u.lease_until IS NULL OR u.lease_until < :now)))
               AND EXISTS (SELECT 1 FROM billing_subscriptions s WHERE s.id = u.subscription_id AND s.workspace_id IN (:enforced))
             ORDER BY u.id
             LIMIT :limit
               FOR UPDATE SKIP LOCKED
        """,
        nativeQuery = true,
    )
    fun lockRecoverableIds(
        @Param("now") now: Instant,
        @Param("limit") limit: Int,
        @Param("enforced") enforced: Collection<String>,
    ): List<String>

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
           and g.startsAt <= :at and g.endsAt > :at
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
