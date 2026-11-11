package com.heymoa.billing.application

import com.heymoa.billing.domain.ProviderScope
import com.heymoa.billing.domain.RemoteApplyCode
import com.heymoa.billing.domain.RemoteTransaction
import com.heymoa.billing.domain.RemoteTransactionReason
import com.heymoa.billing.domain.RemoteTransactionStatus
import com.heymoa.billing.domain.ScanStatus
import com.heymoa.billing.domain.TransactionQuery
import com.heymoa.billing.domain.TransactionScan
import java.time.Instant

/**
 * 거래 수집 저장소(APP-1561). scan 행과 staging 행만 쓴다 — 결제 root·시도·환불은 읽기만 하고(분류의 연결 조회) 잠그지 않는다.
 *
 * 페이지 저장은 부르는 쪽 TX 하나에서 [lockIfCurrent] → [stage] → [updateScan] 순서다. [lockIfCurrent] 가 scan 행을 잠그므로 같은 scan 의
 * 두 저장은 줄을 서고, 뒤에 선 쪽은 앞이 바꾼 세대·cursor 를 보고 물러난다.
 */
interface TransactionCollectionRepository {
    fun createScan(query: TransactionQuery, windowStart: Instant, status: ScanStatus, now: Instant): TransactionScan

    fun findScan(id: String): TransactionScan?

    /** 「할 일이 있나」 한 번. 예정 시각이 된 PENDING·리스가 지난 PROCESSING scan, 분류 전 staging 행, 또는 적용할 때가 된 행. */
    fun hasWork(now: Instant): Boolean

    /** 집을 수 있는 scan 을 `SKIP LOCKED` 로 집어 PROCESSING·세대+1·리스로 바꾼다(자기 TX). */
    fun claimScans(now: Instant, leaseUntil: Instant, limit: Int): List<TransactionScan>

    /**
     * scan 행을 잠그고, 아직 PROCESSING 이며 세대가 [claimGeneration]·cursor 가 [startingAfter] 와 같을 때만(NULL-safe,
     * `IS NOT DISTINCT FROM`) true 다. **부르는 쪽 TX 안에서** 부른다.
     */
    fun lockIfCurrent(scanId: String, claimGeneration: Long, startingAfter: String?): Boolean

    /**
     * 거래를 staging 에 넣는다(상점 안 원격 키 UNIQUE 에 걸리면 넣지 않는다). 같은 키에 금융 지문이 다른 거래는 원 행을 덮지 않고
     * 그 지문만 적어 분류 전(RECEIVED)으로 돌린다 — 격리는 분류가 한다. 새로 넣은 수를 돌려준다.
     */
    fun stage(scanId: String, scope: ProviderScope, transactions: List<RemoteTransaction>, now: Instant): Int

    /** [lockIfCurrent] 로 잠근 scan 을 바꾼다. 잠근 TX 안에서만 부른다. */
    fun updateScan(scanId: String, update: ScanUpdate, now: Instant)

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

    /** scan 이 처음 본 staging 행의 분류별 건수. */
    fun countStagedByStatus(scanId: String): Map<RemoteTransactionStatus, Long>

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

/** 페이지 저장·실패 뒤 scan 의 새 상태. cursor 는 저장한 페이지가 있을 때만 바뀐다. */
data class ScanUpdate(
    val status: ScanStatus,
    val startingAfter: String?,
    val cursorOccurredAt: Instant?,
    val pagesAdded: Int = 0,
    val fetchedAdded: Int = 0,
    val insertedAdded: Int = 0,
    val leaseUntil: Instant? = null,
    val nextAttemptAt: Instant? = null,
    val errorCode: String? = null,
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
