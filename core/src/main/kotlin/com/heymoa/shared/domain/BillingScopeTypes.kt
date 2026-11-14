package com.heymoa.shared.domain

/*
 * 결제 PG 범위의 열거형(PRO-75). 소유는 billing 이지만 설정(`shared/infra/BillingProperties`)이 기본값 타입으로 쓰므로 맨 아래 층에 둔다 —
 * billing 에 두면 shared 가 도메인을 거꾸로 import 한다(rule `architecture` 「여러 도메인이 쓰는 타입은 shared 에」).
 */

enum class BillingProvider {
    FAKE,

    /** 쓸 PG(나이스페이 포스타트, APP-1600). `billing.nicepay.*` 설정이 있을 때만 어댑터가 켜진다. */
    NICEPAY,
}

enum class BillingMode {
    TEST,
    LIVE,
}
