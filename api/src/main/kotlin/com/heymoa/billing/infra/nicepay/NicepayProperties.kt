package com.heymoa.billing.infra.nicepay

import com.heymoa.shared.domain.BillingMode
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * 나이스페이(포스타트, 신 API `/v1`) 어댑터 설정(APP-1600). [clientKey] 가 비어 있으면 어댑터를 만들지 않는다. 키 값은 로그에 남기지 않는다.
 * 호스트는 [mode] 로 정한다(`common_api.md`·`common_test.md`: 운영 `api.nicepay.co.kr`, 샌드박스 `sandbox-api.nicepay.co.kr`).
 * [baseUrl] 은 시험 대역에 붙일 때만 준다. 시간 초과는 문서의 권장값(`common_preparations.md` 「타임아웃 정보」: 연결 5초, 읽기 30초)이다.
 */
@ConfigurationProperties("billing.nicepay")
data class NicepayProperties(
    val clientKey: String = "",
    val secretKey: String = "",
    val mode: BillingMode = BillingMode.TEST,
    val baseUrl: String? = null,
    val connectTimeout: Duration = Duration.ofSeconds(5),
    val readTimeout: Duration = Duration.ofSeconds(30),
) {
    val host: String
        get() = baseUrl?.takeIf { it.isNotBlank() }
            ?: if (mode == BillingMode.LIVE) "https://api.nicepay.co.kr" else "https://sandbox-api.nicepay.co.kr"

    override fun toString(): String = "NicepayProperties(mode=$mode, host=$host)"
}
