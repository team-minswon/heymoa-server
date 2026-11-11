package com.heymoa.billing.application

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

    fun savePeriod(period: UsagePeriod): UsagePeriod

    /** 잠그기 전에는 기간 id 만 읽는다 — 엔티티를 먼저 실으면 잠근 뒤 재조회가 영속성 컨텍스트의 옛 스냅샷을 돌려준다. */
    fun findUsagePeriodIdOfSession(sessionId: String): String?

    /** 기간을 잠근 뒤에 부른다. */
    fun findSessionForUpdate(sessionId: String): UsageSession?

    fun saveSession(session: UsageSession): UsageSession

    /** 공간에 아직 닫히지 않은(RESERVED) 사용 기록이 있는가 — 녹음이 진행 중이다. 잠그지 않는다. */
    fun existsOpenSessionByWorkspaceId(workspaceId: String): Boolean
}
