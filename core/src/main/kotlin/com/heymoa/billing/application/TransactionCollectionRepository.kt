package com.heymoa.billing.application

import com.heymoa.billing.domain.ListGapKind
import com.heymoa.billing.domain.ListGapOutcome
import com.heymoa.billing.domain.ListGapReason
import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import java.time.Instant
import java.time.LocalDate

/**
 * 거래 수집 저장소(APP-1561). staging 행만 쓴다 — 결제 root·시도·환불은 읽기만 하고(분류의 연결 조회) 잠그지 않는다.
 */
interface TransactionCollectionRepository {
    /** 결제 시도가 있는 상점(provider·mode·merchant). 수집은 이 상점마다 한 번 읽는다. */
    fun findPaymentScopes(): List<ProviderScope>

    /** 「할 일이 있나」 한 번. 분류 전 staging 행, 또는 적용할 때가 된 행. */
    fun hasWork(now: Instant): Boolean

    /**
     * 거래를 staging 에 넣는다(상점 안 원격 키 UNIQUE 에 걸리면 넣지 않는다 — 같은 거래를 다시 읽어도 분류·적용한 상태를 건드리지 않는다).
     * 같은 키에 금융 지문이 다른 거래는 원 행을 덮지 않고 그 지문만 적어 분류 전(RECEIVED)으로 돌린다 — 격리는 분류가 한다(같은 다른 지문은
     * 한 번만). 새로 넣은 수를 돌려준다.
     */
    fun stage(scope: ProviderScope, transactions: List<RemoteTransaction>, now: Instant): Int

    /**
     * 한 날의 수집 결과를 적는다(APP-1585). [complete] 면 그날을 처음 다 읽은 시각을 남기고, 아니면 아직 다 읽지 못한 날로 남긴다 — 앞서 다 읽은
     * 날을 덜 읽음으로 되돌리지 않는다. 이어 읽기용 상태가 아니라 [dropDaysBefore] 가 「한 번도 다 읽지 못한 날」을 알아보려는 기록이다.
     */
    fun recordDay(scope: ProviderScope, day: LocalDate, complete: Boolean, now: Instant)

    /** [oldest] 보다 앞선 날의 기록을 지우고, 그 가운데 한 번도 다 읽지 못한 날을 돌려준다(인스턴스가 여럿이어도 한 곳만 받는다). */
    fun dropDaysBefore(oldest: LocalDate): List<Pair<ProviderScope, LocalDate>>

    fun findReceivedIds(limit: Int): List<String>

    /** 분류 전 행을 잠근다(`SKIP LOCKED`). 이미 분류됐거나 남이 쥐고 있으면 null. 부르는 쪽 TX 안에서. */
    fun lockReceived(id: String): StagedTransaction?

    fun classify(id: String, classification: Classification, now: Instant)

    fun findAttemptIdByPaymentKey(scope: ProviderScope, paymentKey: String): String?

    fun findAttemptIdByOrderId(scope: ProviderScope, orderId: String): String?

    /**
     * 이 시도에 이어진 원격 거래 중 사람이 봐야 할 격리(목록·조회 모순)가 있는가. 조회 한도 초과(`LOOKUP_EXHAUSTED`)는 「몰랐다」일 뿐이라 세지
     * 않는다. 승인 결과 TX 가 결과 불명 때 세운 수동 확인을 내려도 되는지 본다.
     */
    fun existsContradictionFor(attemptId: String): Boolean

    /**
     * 반대 방향 대사(APP-1658). [scope] 의 우리 SUCCEEDED 승인·환불 중 [day](한국 날짜)에 승인·완료됐고 [notAfter] 이전이며, 짝인 목록 거래가
     * 저장돼 있지 않고(승인은 같은 주문번호의 승인 `DONE` 행, 환불은 같은 취소 거래 키의 행), 아직 [recordListGapCheck] 로 확인한 적 없는 것.
     * 잠그지 않는다.
     */
    fun findListGapCandidates(scope: ProviderScope, day: LocalDate, notAfter: Instant): List<ListGapCandidate>

    /** 확인 결과를 대상마다 한 번만 적는다. 이미 적혀 있으면(다른 인스턴스가 먼저) 적지 않고 false. 대상 행을 잠근 TX 안에서 부른다. */
    fun recordListGapCheck(
        candidate: ListGapCandidate,
        day: LocalDate,
        outcome: ListGapOutcome,
        reason: ListGapReason?,
        now: Instant,
    ): Boolean

    /** 다시 볼 때가 된 PENDING_APPLY·리스가 지난 APPLYING 을 `SKIP LOCKED` 로 집어 APPLYING·세대+1·리스로 바꾼다(자기 TX). */
    fun claimApplicable(now: Instant, leaseUntil: Instant, limit: Int): List<ApplyClaim>

    /** 행을 잠그고, 아직 APPLYING 이며 세대가 [claimGeneration] 일 때만 true 다. **부르는 쪽 TX 안에서** 부른다. */
    fun lockApplying(id: String, claimGeneration: Long): Boolean

    /** [lockApplying] 으로 잠근 행을 닫거나 다시 볼 시각으로 돌린다. 잠근 TX 안에서만 부른다. */
    fun finishApply(id: String, outcome: ApplyOutcome, now: Instant)
}

/** 적용 작업자가 집은 행. 분류가 이은 시도([attempt])와 진행 중이던 환불([refundId])을 싣는다. */
data class ApplyClaim(
    val id: String,
    val scope: ProviderScope,
    val transaction: RemoteTransaction,
    val reason: RemoteTransactionReason,
    val attempt: AttemptLink,
    val refundId: String?,
    val claimGeneration: Long,
)

/** 적용 결과. [RemoteTransactionStatus.PENDING_APPLY] 면 [nextApplyAt] 에 다시 본다. */
data class ApplyOutcome(
    val status: RemoteTransactionStatus,
    val code: RemoteApplyCode? = null,
    val nextApplyAt: Instant? = null,
)

data class StagedTransaction(
    val id: String,
    val scope: ProviderScope,
    val transaction: RemoteTransaction,
    val conflictingFingerprint: String?,
)

data class Classification(
    val status: RemoteTransactionStatus,
    val reason: RemoteTransactionReason?,
    val attempt: AttemptLink? = null,
    val refundId: String? = null,
)

data class AttemptLink(val attemptId: String, val subscriptionId: String, val contractId: String)

/** 목록에 짝이 없는 우리 승인([ListGapKind.ATTEMPT]) 또는 환불([ListGapKind.REFUND]) 하나. [id] 는 그 행의 id. */
data class ListGapCandidate(val kind: ListGapKind, val id: String)
