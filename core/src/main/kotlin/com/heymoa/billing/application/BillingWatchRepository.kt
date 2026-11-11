package com.heymoa.billing.application

import java.time.Instant

/**
 * 결제 이상 감시가 세는 것(APP-1575). 한 질의로 센다 — 식별자·금액은 싣지 않는다.
 *
 * - 밀린 일: 예정 시각이나 리스가 [BillingWatchRepository.count] 의 `staleBefore` 보다 앞인 PENDING·PROCESSING·UNKNOWN(등록은 발급 대기·발급 중·결과 불명)
 * - 수동 확인 대기: 수동 확인이 선 승인·환불, 회복 불가로 닫힌 등록, 격리된 원격 거래, 삭제 한도를 넘긴 수단
 * - 불변식 감사: DB 제약으로 못 옮긴 금전·권한 정합(contract.md 「불변식」)
 * - 상품 버전 변경 종료: 최근 기간 끝으로 끝났는데 상품 버전이 지금 설정과 다른 구독(`reason=policy_changed`)
 */
data class BillingWatchCounts(
    val stalledAttempts: Long = 0,
    val stalledRefunds: Long = 0,
    val stalledSetups: Long = 0,
    val reviewAttempts: Long = 0,
    val reviewRefunds: Long = 0,
    val unrecoverableSetups: Long = 0,
    val quarantinedTransactions: Long = 0,
    val keyDeletionReviews: Long = 0,
    /** ① SUCCEEDED 승인인데 지급·효과 슬롯 환불·수동 확인이 모두 없다. */
    val unboundApprovals: Long = 0,
    /** ② PAID cycle 인데 SUCCEEDED 승인이 없다. */
    val paidCyclesWithoutApproval: Long = 0,
    /** ③ ACTIVE 구독인데 유효한 PAID·GRACE 지급이 없다(기간 끝과 갱신 tick 사이는 `staleBefore` 까지 봐준다). */
    val activeWithoutGrant: Long = 0,
    /** ④ 환불 SUCCEEDED 인데 그 승인의 지급이 ACTIVE 다. */
    val refundedWithActiveGrant: Long = 0,
    val policyEndedSubscriptions: Long = 0,
) {
    val clear: Boolean get() = this == BillingWatchCounts()
}

interface BillingWatchRepository {
    /** [staleBefore] 보다 앞이면 밀린 것, [policyEndedSince] 뒤에 끝난 구독만 상품 버전 변경 종료로 센다. [policyVersion] 은 지금 상품 버전이다. */
    fun count(now: Instant, staleBefore: Instant, policyEndedSince: Instant, policyVersion: String): BillingWatchCounts
}
