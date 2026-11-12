package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession

/**
 * 녹음 사용량 저장소(APP-1562). 잠금 순서는 **기간 → 세션 기록**이다. subscription 행은 잠그지 않는다 — 결제 결과 TX 의
 * subscription → … → grant 순서와 엇갈리지 않게.
 */
interface RecordingUsageRepository {
    /** 그 달의 FREE 지급을 없으면 넣는다(UNIQUE(root, 종류, 키) 에 걸리면 넣지 않는다). 있든 없든 저장된 지급을 돌려준다. */
    fun insertFreeGrantIfAbsent(grant: EntitlementGrant): EntitlementGrant

    /** [grantId] 의 기간 잔고를 없으면 만든다(UNIQUE(grant_id) 에 걸리면 만들지 않는다). 잠그지 않는다. */
    fun openPeriodIfAbsent(period: UsagePeriod): UsagePeriod

    fun findPeriodByGrantId(grantId: String): UsagePeriod?

    fun findPeriodByIdForUpdate(id: String): UsagePeriod?

    /**
     * 이 구독의 유료 결제 기간 [period](같은 시작·끝)에 속한 지급(PAID·RENEWAL_PENDING, 상태 무관)들의 기간 잔고 사용 합. 갱신 대기 중 시작한
     * 녹음은 RENEWAL_PENDING 지급의 잔고에 쌓이고 승인되면 같은 기간의 PAID 지급이 새로 생기므로, 그 결제 기간의 녹음은 두 잔고에 나뉜다.
     * 조회의 사용량과 운영자가 볼 「그 결제 기간의 녹음 합계」가 같은 값을 쓴다. 잠그지 않는다.
     */
    fun sumUsedSamplesOfPaidPeriod(subscriptionId: String, period: BillingPeriod): Long

    fun savePeriod(period: UsagePeriod): UsagePeriod

    /** 잠그기 전에는 기간 id 만 읽는다 — 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려준다. */
    fun findUsagePeriodIdOfSession(sessionId: String): String?

    /** 기간을 잠근 뒤에 부른다. */
    fun findSessionForUpdate(sessionId: String): UsageSession?

    fun saveSession(session: UsageSession): UsageSession

    /**
     * 공간에 아직 닫히지 않은(READY·ACTIVE) 전사 세션이 몇 개인가 — 녹음이 진행 중이다. 사용 기록이 아니라 녹음 본체의 세션 상태를 본다:
     * 세션을 닫는 모든 경로(완료·중단·만료·워치독·삭제)가 이미 그 상태를 바꾸므로 열림 표시를 따로 풀 길이 없다. 잠그지 않는다.
     */
    fun countOpenRecordingsByWorkspaceId(workspaceId: String): Long
}
