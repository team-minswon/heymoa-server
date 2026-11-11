package com.heymoa.billing.infra.fakepg

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 독립 프로세스 fake PG(`docs/issues/PRO-75-billing/fake-pg`)에 붙는 어댑터 설정. `billing.fake.enabled`·`mutation-retry-window` 는
 * core 의 `BillingProperties.fake` 가 정본이고, 여기서는 HTTP 접속값만 받는다(같은 prefix 를 두 클래스가 바인딩해도 모르는 키는 무시된다).
 * 기본값은 fake 서버의 기본 시험 상점이다 — 어댑터는 `billing.fake.enabled=true` 일 때만 빈이 된다.
 */
@ConfigurationProperties("billing.fake")
data class FakePgProperties(
    val baseUrl: String = "http://localhost:18080",
    /** 브라우저가 카드 인증 페이지로 가는 fake 주소. 서버가 붙는 주소([baseUrl])와 다를 때만 준다(컨테이너 안 주소 등). */
    val browserBaseUrl: String? = null,
    val secretKey: String = "test_sk_fake_a",
    /** 이 어댑터가 선언하는 scope 의 상점. 요청의 scope 가 다르면 보내지 않는다. 새 contract 의 scope(`merchantScope`)도 이 값이다. 비우면 어댑터 생성이 실패한다. */
    val merchantId: String = "heymoa-fake",
    val connectTimeout: Duration = Duration.ofSeconds(2),
    val readTimeout: Duration = Duration.ofSeconds(10),
)
