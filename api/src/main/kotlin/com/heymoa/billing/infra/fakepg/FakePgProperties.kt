package com.heymoa.billing.infra.fakepg

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

@ConfigurationProperties("billing.fake")
data class FakePgProperties(
    val baseUrl: String = "http://localhost:18080",
    val secretKey: String = "test_sk_fake_a",
    val merchantId: String = "heymoa-fake",
    val connectTimeout: Duration = Duration.ofSeconds(2),
    val readTimeout: Duration = Duration.ofSeconds(10),
)
