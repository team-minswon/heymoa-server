package com.heymoa.billing.infra.crypto

import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * PG 비밀값 암호화 설정(`billing.secret.*`). 이 어댑터만 읽어 api 에 둔다. 비어 있으면 결제를 쓰는 순간 실패한다 —
 * 운영은 집행 공간이 없어 결제를 부르지 않으므로 기동은 막지 않는다. [toString] 은 키를 싣지 않는다.
 */
@ConfigurationProperties("billing.secret")
data class BillingSecretProperties(
    val key: String = "",
    /** hex 문자열. */
    val salt: String = "",
    val keyVersion: String = "v1",
) {
    val configured: Boolean get() = key.isNotBlank() && salt.isNotBlank()

    override fun toString(): String = "BillingSecretProperties(configured=$configured, keyVersion=$keyVersion)"
}
