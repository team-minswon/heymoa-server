package com.heymoa.shared.domain

/*
 * 결제 PG 범위의 열거형(PRO-75). 소유는 billing 이지만 설정(`shared/infra/BillingProperties`)이 기본값 타입으로 쓰므로 맨 아래 층에 둔다 —
 * billing 에 두면 shared 가 도메인을 거꾸로 import 한다(rule `architecture` 「여러 도메인이 쓰는 타입은 shared 에」).
 */

enum class BillingProvider {
    FAKE,

    /** 쓸 PG(2026-11-12). 어댑터가 아직 없어 이 값을 기본 provider 로 두면 계약이 생기지 않고 구매 시작이 `BILLING_NOT_AVAILABLE` 이다. */
    PAYPLE,
}

enum class BillingMode {
    TEST,
    LIVE,
}
