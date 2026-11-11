package com.heymoa.shared.domain

/*
 * 결제 PG 범위의 열거형(PRO-75). 소유는 billing 이지만 설정(`shared/infra/BillingProperties`)이 기본값 타입으로 쓰므로 맨 아래 층에 둔다 —
 * billing 에 두면 shared 가 도메인을 거꾸로 import 한다(rule `architecture` 「여러 도메인이 쓰는 타입은 shared 에」).
 */

enum class BillingProvider {
    FAKE,
    TOSS,

    /** web 계약에 노출된 값이라 남긴다. 어댑터가 없어 이 값으로 계약이 생기지 않는다(DB CHECK 도 받지 않는다). */
    PAYPLE,
}

enum class BillingMode {
    TEST,
    LIVE,
}
