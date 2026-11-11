package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingCommand
import com.heymoa.billing.domain.BillingOperation
import com.heymoa.billing.domain.Contract
import com.heymoa.billing.domain.Cycle
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.PaymentAttempt
import com.heymoa.billing.domain.PaymentMethod
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.Setup
import com.heymoa.billing.domain.Subscription
import java.time.Instant

/*
 * 결제 저장소(PRO-75). 공통 규약:
 * - `save` 는 저장된 모델을 돌려준다(id·감사 시각이 채워진 새 인스턴스). id 가 있으면 저장된 행을 읽어 바뀔 수 있는 값만 반영한다.
 * - `save` 는 **그 자리에서 flush 한다.** 부분 UNIQUE(OPEN cycle·효과 슬롯·진행 중 등록·명령 키) 위반이 부르는 쪽의 `catch` 안에서
 *   올라와야 하고(`DbConstraint.violates`), 확정 실패 UPDATE 가 새 시도 INSERT 보다 먼저 나가야 한다.
 * - 잠금 순서는 contract.md 「잠금 순서」다. 명령: workspace → root → cycle → attempt. 결과: root → cycle → attempt → grant.
 * - `…ForUpdate` 는 **잠근 뒤의 DB 상태**를 돌려준다. 같은 TX 가 잠그기 전에 같은 행을 읽었어도 그 스냅샷이 아니다.
 *   잠그기 전에 root 를 찾을 때는 엔티티를 올리지 않는 식별자 조회(`findRefById`·`findSubscriptionIdById`)를 쓴다.
 * - `claim*` 은 그 자체가 짧은 claim TX 다(`FOR UPDATE SKIP LOCKED` 로 집고 세대를 올리고 리스를 건 뒤 커밋). 외부 호출은 그 뒤에 한다.
 *   집행 대상([enforcedWorkspaceIds]) 밖 공간의 행은 **아직 보내지 않은 것**을 집지 않는다. 이미 보낸 승인의 조회 복구만 집행과 무관하다.
 */

/** 승인 시도가 속한 root·cycle. 결과 TX 가 잠그기 전에 읽는 값이라 엔티티가 아니다. */
data class AttemptRef(val subscriptionId: String, val cycleId: String)

interface SubscriptionRepository {
    fun save(subscription: Subscription): Subscription

    fun findById(id: String): Subscription?

    fun findByWorkspaceId(workspaceId: String): Subscription?

    /** 명령 TX 에서 workspace 행을 잠근 뒤에 부른다. */
    fun findByWorkspaceIdForUpdate(workspaceId: String): Subscription?

    /** 결과 TX 의 첫 잠금. workspace 를 나중에 잠그지 않는다. */
    fun findByIdForUpdate(id: String): Subscription?

    /**
     * 갱신 tick 후보. 집행 대상 공간의, 유료 기간이 [now] 까지 끝난 ACTIVE root 와 유예가 끝난(그 갱신 cycle 의 GRACE 지급 끝, 지급이 없으면 기간 끝이 [pastDueCutoff] 이전) PAST_DUE root 의
     * id 다(잠그지 않는다). **처리해도 무효과일 행(갱신이 이미 열림·미정산 대기·결과 불명 시도)은 뺀다** — 앞자리를 막지 않게.
     * [policyVersion] 은 지금 상품 버전이다(다르면 끝낼 행이라 미정산이 있어도 넣는다). 처리는 root 마다 잠그고 다시 본다.
     */
    fun findRenewalDueIds(
        now: Instant,
        pastDueCutoff: Instant,
        policyVersion: String,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<String>
}

interface ContractRepository {
    fun save(contract: Contract): Contract

    fun findById(id: String): Contract?
}

interface CycleRepository {
    fun save(cycle: Cycle): Cycle

    fun findById(id: String): Cycle?

    fun findByIdForUpdate(id: String): Cycle?

    /** 조회 화면용. 잠그지 않는다. */
    fun findOpenBySubscriptionId(subscriptionId: String): Cycle?

    /** root 잠금 아래에서 기존 OPEN 을 재사용하려고 읽는다. root 당 OPEN 은 하나다. */
    fun findOpenBySubscriptionIdForUpdate(subscriptionId: String): Cycle?
}

interface PaymentAttemptRepository {
    fun save(attempt: PaymentAttempt): PaymentAttempt

    fun findById(id: String): PaymentAttempt?

    fun findRefById(id: String): AttemptRef?

    /** 결과 TX 가 잠그고 `claimGeneration`·상태를 보고 반영 여부를 정한다. */
    fun findByIdForUpdate(id: String): PaymentAttempt?

    /** 시도 번호 순. 다음 번호는 마지막 번호 + 1 이다(`uq_billing_payment_attempts_number`). */
    fun findAllByCycleId(cycleId: String): List<PaymentAttempt>

    /**
     * 새 구매·재결제·갱신 가드. PENDING·PROCESSING·UNKNOWN 이거나 수동 확인이 걸린 **승인 시도 또는 환불**이 있는가. 금전 결과가 정해지지
     * 않은 root 에 새 청구를 얹지 않는다 — 두 표를 한 질의로 본다(가드 자리가 넷이라 한쪽만 고치는 일이 없게).
     */
    fun existsUnsettledBySubscriptionId(subscriptionId: String): Boolean

    /**
     * 한 번도 안 보낸(`first_dispatched_at` 이 없는) 시도를 같은 계약의 [method] 로 다시 묶는다(수단·수단 버전·customerKey). 첫 전송 뒤 불변인
     * 열이라 엔티티가 덮지 못하므로 조건부 UPDATE 로 한다. 잠근 행에서만 부르고, 다시 읽은 시도를 돌려준다.
     */
    fun rebindUndispatched(attempt: PaymentAttempt, method: PaymentMethod): PaymentAttempt

    /** 내 결제 내역. [userId] 가 결제자인 수단으로 청구된 시도를 최신순으로. 아직 보내지 않은 PENDING 은 뺀다. */
    fun findAllByPayerUserId(userId: String, limit: Int): List<PaymentAttempt>

    /** 실행 tick. 집행 대상 공간의, 예정 시각이 된 PENDING 을 집어 PROCESSING·세대+1·리스로 바꿔 돌려준다. */
    fun claimDue(now: Instant, leaseUntil: Instant, limit: Int, enforcedWorkspaceIds: Set<String>): List<PaymentAttempt>

    /**
     * 복구 tick. 리스가 지난 PROCESSING 과 예정 시각이 된 UNKNOWN 을 집는다(UNKNOWN → PROCESSING). 조회로 확정한다.
     * 이미 보낸 시도는 집행 대상이 아니어도 집는다 — 돈이 나갔을 수 있다.
     */
    fun claimRecoverable(
        now: Instant,
        leaseUntil: Instant,
        limit: Int,
        enforcedWorkspaceIds: Set<String>,
    ): List<PaymentAttempt>
}

/** 환불이 속한 root·원 승인. 결과 TX 가 잠그기 전에 읽는 값이라 엔티티가 아니다. */
data class RefundRef(val subscriptionId: String, val paymentAttemptId: String)

/**
 * 환불. 잠금은 결과 TX 의 root → cycle → attempt → **refund** → grant 다. claim 은 승인과 같은 패턴이지만 집행 필터가 다르다 —
 * **COMPENSATION 은 집행 여부와 무관하게 집는다**(이미 받은 돈을 돌려주는 일이다). 그 밖의 아직 안 보낸 환불은 집행 대상일 때만 집는다.
 */
interface RefundRepository {
    fun save(refund: Refund): Refund

    fun findById(id: String): Refund?

    fun findRefById(id: String): RefundRef?

    fun findByIdForUpdate(id: String): Refund?

    /** 원 승인의 효과 슬롯(PENDING·PROCESSING·UNKNOWN·SUCCEEDED)을 쥔 환불. 결과 TX 가 재사용하려고 읽는다. */
    fun findEffectSlotByAttemptId(attemptId: String): Refund?

    /** 조회 화면용. 원 승인의 가장 최근 환불. */
    fun findLatestByAttemptId(attemptId: String): Refund?

    /** 조회 화면용. root 의 가장 최근 환불. */
    fun findLatestBySubscriptionId(subscriptionId: String): Refund?

    fun claimDue(now: Instant, leaseUntil: Instant, limit: Int, enforcedWorkspaceIds: Set<String>): List<Refund>

    /** 리스가 지난 PROCESSING·예정 시각이 된 UNKNOWN, 그리고 실행 tick 이 쉬는 동안의 PENDING COMPENSATION 을 집는다. */
    fun claimRecoverable(now: Instant, leaseUntil: Instant, limit: Int, enforcedWorkspaceIds: Set<String>): List<Refund>
}

interface PaymentMethodRepository {
    fun save(method: PaymentMethod): PaymentMethod

    fun findById(id: String): PaymentMethod?

    fun findActiveBySubscriptionId(subscriptionId: String): PaymentMethod?

    /** 같은 상점에서 같은 원격 키가 이미 있는가. 다른 root·계약이면 자동 연결하지 않고 격리한다. */
    fun findByScopeAndFingerprint(scope: ProviderScope, fingerprint: ByteArray): PaymentMethod?

    /** 다음 수단 버전은 이 값 + 1 이다. 없으면 0. root 잠금 아래에서 부른다. */
    fun maxMethodVersion(subscriptionId: String): Long

    /** root 잠금 뒤에 부른다(잠금 순서 root → method). */
    fun findByIdForUpdate(id: String): PaymentMethod?

    /** root 의 모든 수단. 빌링키 삭제 의도를 남길 때 root 잠금 아래에서 부른다. */
    fun findAllBySubscriptionId(subscriptionId: String): List<PaymentMethod>

    /** 삭제 worker 후보(잠그지 않는다). 삭제 의도가 있고 암호문이 남았으며 다음 시각이 된 수단이다. 처리는 root → method 를 잠그고 다시 본다. */
    fun findKeyDeletionDueIds(now: Instant, limit: Int): List<String>
}

interface SetupRepository {
    fun save(setup: Setup): Setup

    fun findById(id: String): Setup?

    fun findSubscriptionIdById(id: String): String?

    fun findByIdForUpdate(id: String): Setup?

    /** 공개 callback 이 root 없이 찾는다. */
    fun findByStateDigestForUpdate(stateDigest: ByteArray): Setup?

    fun findInProgressBySubscriptionId(subscriptionId: String): Setup?

    /** 실행 tick. 집행 대상 공간의, 예정 시각이 된 발급 대기 ISSUING(리스 없음)을 집는다. */
    fun claimDue(now: Instant, leaseUntil: Instant, limit: Int, enforcedWorkspaceIds: Set<String>): List<Setup>

    /**
     * 복구 tick. 집행 대상 공간의, 리스가 지난 ISSUING 과 예정 시각이 된 ISSUE_UNKNOWN 을 집는다. 상태는 그대로다.
     * 발급은 조회가 없어 복구가 곧 재전송이므로 집행 밖이면 집지 않는다.
     */
    fun claimRecoverable(now: Instant, leaseUntil: Instant, limit: Int, enforcedWorkspaceIds: Set<String>): List<Setup>

    /** 만료 sweep 후보. 시작 전(CREATED·AUTHORIZED)이고 만료 시각이 지난 것의 id 다. 닫기는 행마다 잠그고 다시 본다. */
    fun findExpiredBeforeStartIds(now: Instant, limit: Int): List<String>
}

interface BillingCommandRepository {
    fun save(command: BillingCommand): BillingCommand

    fun find(
        actorUserId: String,
        subscriptionId: String,
        operation: BillingOperation,
        requestKey: String,
    ): BillingCommand?
}

interface EntitlementGrantRepository {
    fun save(grant: EntitlementGrant): EntitlementGrant

    /** [at] 에 유효한(ACTIVE 이고 `[startsAt, endsAt)` 안) 지급. 만료는 UPDATE 하지 않으므로 이 조회가 판정이다. */
    fun findEffective(subscriptionId: String, at: Instant): List<EntitlementGrant>

    fun findBySourcePaymentAttemptId(attemptId: String): EntitlementGrant?

    /** (root, 출처 종류, 출처 키) 는 유일하다. 갱신 cycle 의 미납 유예 지급(`GRACE:{cycleId}`)을 찾는다. */
    fun findBySource(subscriptionId: String, sourceKind: GrantSourceKind, sourceKey: String): EntitlementGrant?
}
