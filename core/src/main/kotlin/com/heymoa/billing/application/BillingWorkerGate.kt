package com.heymoa.billing.application

import com.heymoa.shared.infra.BillingProperties
import org.springframework.stereotype.Component

/**
 * 결제 worker(실행·복구·갱신·수집·분류·적용 tick)를 돌릴지. 집행 목록이 비어 있지 않거나 결제 root 행(`billing_subscriptions`)이 하나라도
 * 있으면 연다 — 목록은 새 구매를 시작할 수 있는가만 가르고, 이미 생긴 행(보낸 승인의 조회 복구·보상 환불·갱신·빌링키 삭제)은 목록을 비워도
 * 끝까지 처리해야 한다. 한 번 열리면 그 프로세스가 사는 동안 다시 묻지 않는다(root 행은 지우지 않는다). 목록도 행도 없으면(운영 기본)
 * tick 마다 존재 확인 쿼리 한 번이다.
 */
@Component
class BillingWorkerGate(private val properties: BillingProperties, private val subscriptions: SubscriptionRepository) {
    @Volatile
    private var rootSeen = false

    fun isOpen(): Boolean {
        if (rootSeen || properties.enforcedWorkspaceIds.isNotEmpty()) return true
        rootSeen = subscriptions.existsAny()
        return rootSeen
    }
}
