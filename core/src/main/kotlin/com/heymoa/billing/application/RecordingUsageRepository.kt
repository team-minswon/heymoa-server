package com.heymoa.billing.application

import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.EntitlementGrant
import com.heymoa.billing.domain.UsagePeriod
import com.heymoa.billing.domain.UsageSession

interface RecordingUsageRepository {
    fun insertFreeGrantIfAbsent(grant: EntitlementGrant): EntitlementGrant

    fun openPeriodIfAbsent(period: UsagePeriod): UsagePeriod

    fun findPeriodByGrantId(grantId: String): UsagePeriod?

    fun findPeriodByIdForUpdate(id: String): UsagePeriod?

    fun sumUsedSamplesOfPaidPeriod(subscriptionId: String, period: BillingPeriod): Long

    fun savePeriod(period: UsagePeriod): UsagePeriod

    /** 잠그기 전에는 기간 id 만 읽습니다. 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려줍니다. */
    fun findUsagePeriodIdOfSession(sessionId: String): String?

    fun findSessionForUpdate(sessionId: String): UsageSession?

    fun saveSession(session: UsageSession): UsageSession

    fun countOpenRecordingsByWorkspaceId(workspaceId: String): Long
}
