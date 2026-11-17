package com.heymoa.billing.infra.nicepay

import com.heymoa.shared.domain.BillingMode
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/** 시간 초과 기본값은 나이스페이 권장값(연결 5초, 읽기 30초)입니다. 호스트는 [mode] 로 정하고 [baseUrl] 은 시험 대역에 붙일 때만 줍니다. */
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
