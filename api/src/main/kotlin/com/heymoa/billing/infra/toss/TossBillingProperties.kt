package com.heymoa.billing.infra.toss

import com.heymoa.shared.domain.BillingMode
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 토스페이먼츠 자동결제 어댑터 설정(`billing.toss.*`). [enabled] 가 아니면 어댑터 빈이 없다.
 * 검증은 어댑터 생성 때 한다 — 꺼져 있을 때 비어 있는 값이 기동을 막지 않게.
 */
@ConfigurationProperties("billing.toss")
data class TossBillingProperties(
    val enabled: Boolean = false,
    val baseUrl: String = "https://api.tosspayments.com",
    /** 서버 전용 시크릿 키(`test_sk_…`). 브라우저·로그·응답에 싣지 않는다. */
    val secretKey: String = "",
    /** SDK 가 받는 공개 키(`test_ck_…`). */
    val clientKey: String = "",
    val merchantId: String = "",
    /** 이번 범위는 TEST 뿐이다. LIVE 면 어댑터가 뜨지 않는다. */
    val mode: BillingMode = BillingMode.TEST,
    /** 카드 등록 성공·실패 때 토스가 되돌려 보낼 서버 callback 주소(origin 포함). setupId·state 쿼리는 어댑터가 붙인다. */
    val successUrl: String = "",
    val failUrl: String = "",
    val connectTimeout: Duration = Duration.ofSeconds(3),
    /** 자동결제 승인은 최대 60초가 걸린다고 문서가 안내해 그보다 길게 둔다. */
    val readTimeout: Duration = Duration.ofSeconds(70),
    /** 멱등키 유효 15일에서 여유를 뺀 값. 첫 전송 시각이 토스 수신 시각보다 이를 수 있어서다. */
    val mutationRetryWindow: Duration = Duration.ofDays(14),
    /** `TossPayments-Test-Code` 헤더 값(재현할 에러 코드). 서버 설정으로만 주입되고 TEST 에서만 쓴다. */
    val testCode: String? = null,
) {
    override fun toString(): String = "TossBillingProperties(enabled=$enabled, mode=$mode, merchantId=$merchantId)"
}
