package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingReviewKind
import java.time.Instant

/**
 * 결제 이상 감시가 세는 것(APP-1575). 한 질의로 센다 — 식별자·금액은 싣지 않는다.
 *
 * - 밀린 일: 예정 시각이나 리스가 [BillingWatchRepository.count] 의 `staleBefore` 보다 앞인 PENDING·PROCESSING·UNKNOWN(등록은 리스가 지난 발급 중),
 *   전송 기록 없이 PROCESSING 인데 예정 시각이 `staleBefore` 보다 앞인 승인(보낼 준비가 계속 실패해 복구가 다시 집어 리스가 늘 살아 있다),
 *   대사 적체(생성이 `staleBefore` 보다 앞인 RECEIVED·PENDING_APPLY 와 리스가 지난 APPLYING 원격 거래 — 재시도마다 바뀌는 갱신 시각이 아니라
 *   생성 시각으로 잰다)
 * - 수동 확인 대기: 수동 확인이 선 승인·환불, 격리된 원격 거래, 삭제 한도를 넘긴 수단
 * - 불변식 감사: DB 제약으로 못 옮긴 금전·권한 정합(contract.md 「불변식」)
 * - 상품 버전 변경 종료: 최근 기간 끝으로 끝났는데 상품 버전이 지금 설정과 다른 구독(`reason=policy_changed`)
 * - 결과 불명(게이지만, [BillingMetrics]): UNKNOWN 승인·환불 수와 그중 가장 이른 첫 전송 시각. 알림 줄([alarm])에는 들지 않는다
 */
data class BillingWatchCounts(
    val stalledAttempts: Long = 0,
    val stalledRefunds: Long = 0,
    val stalledSetups: Long = 0,
    val stalledRemoteTransactions: Long = 0,
    val reviewAttempts: Long = 0,
    val reviewRefunds: Long = 0,
    val quarantinedTransactions: Long = 0,
    val keyDeletionReviews: Long = 0,
    /** ① SUCCEEDED 승인인데 지급·효과 슬롯 환불·수동 확인이 모두 없다. */
    val unboundApprovals: Long = 0,
    /** ② PAID cycle 인데 SUCCEEDED 승인이 없다. */
    val paidCyclesWithoutApproval: Long = 0,
    /** ③ ACTIVE 구독인데 유효한 PAID·RENEWAL_PENDING 지급이 없다(기간 끝과 갱신 tick 사이는 `staleBefore` 까지 봐준다). */
    val activeWithoutGrant: Long = 0,
    /** ④ 환불 SUCCEEDED 인데 그 승인의 지급이 ACTIVE 다. */
    val refundedWithActiveGrant: Long = 0,
    val policyEndedSubscriptions: Long = 0,
    val unknownAttempts: Long = 0,
    val unknownRefunds: Long = 0,
    val oldestUnknownSince: Instant? = null,
) {
    /** ERROR 줄이 보는 건수. 결과 불명은 밀린 일(stalled)로 이미 세고, 경과 시각이 tick 마다 달라 반복 억제를 깨므로 뺀다. */
    val alarm: BillingWatchCounts get() = copy(unknownAttempts = 0, unknownRefunds = 0, oldestUnknownSince = null)

    val clear: Boolean get() = alarm == BillingWatchCounts()
}

/**
 * 사람이 봐야 하는 항목 한 줄(APP-1576 운영자 목록). 감시의 수동 확인 대기 건수와 **같은 조건**에서 나온다 — 조건은 저장소 구현 한 곳에 있다.
 * 빌링키·카드·이메일은 싣지 않는다. [reason] 은 오류 코드·격리 사유·실패 코드다.
 */
data class BillingReview(
    val kind: BillingReviewKind,
    val id: String,
    val workspaceId: String?,
    val subscriptionId: String?,
    val orderId: String?,
    val amountKrw: Long?,
    val status: String,
    val reason: String?,
    val createdAt: Instant,
)

/** 첫 전송 뒤 `billing.unknown-alert-after` 를 넘겨 감시가 수동 확인을 세운 승인 시도. 경보 줄에 싣는 식별자뿐이다. */
data class OverdueCharge(val attemptId: String, val workspaceId: String?, val orderId: String, val errorCode: String?)

interface BillingWatchRepository {
    /**
     * 전송 기록이 있는데 확정되지 않은(PROCESSING·UNKNOWN) 승인 중 첫 전송이 [dispatchedBefore] 이전이고 수동 확인이 아직 없는 것에 수동 확인을
     * 세운다(한 번의 UPDATE). 결과 TX 가 쥔 행은 건너뛰고 다음 감시가 본다. 세운 것을 돌려준다.
     */
    fun flagOverdueCharges(dispatchedBefore: Instant, now: Instant): List<OverdueCharge>

    /** [staleBefore] 보다 앞이면 밀린 것, [policyEndedSince] 뒤에 끝난 구독만 상품 버전 변경 종료로 센다. [policyVersion] 은 지금 상품 버전이다. */
    fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String): BillingWatchCounts

    /** 수동 확인 대기 다섯 종류 전부(오래된 것부터). 「확인함」을 남긴 회복 불가 등록·격리 거래·키 삭제는 빠진다. */
    fun findReviews(): List<BillingReview>

    /** [findReviews] 와 같은 조건의 한 항목. 대기가 아니면 null. */
    fun findReview(kind: BillingReviewKind, id: String): BillingReview?
}

/** 운영 명령 감사 기록(`billing_operator_actions`). 추가만 한다 — 고치거나 지우는 메서드가 없다. */
interface BillingOperatorActionRepository {
    fun findByRequestKey(operatorUserId: String, requestKey: String): BillingOperatorAction?

    /** 저장한 줄(id·시각이 채워진)을 돌려준다. */
    fun save(action: BillingOperatorAction): BillingOperatorAction
}
