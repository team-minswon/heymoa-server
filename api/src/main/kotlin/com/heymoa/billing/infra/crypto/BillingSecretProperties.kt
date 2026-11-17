package com.heymoa.billing.infra.crypto

import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties("billing.secret")
data class BillingSecretProperties(val key: String = "", val salt: String = "") {
    val configured: Boolean get() = key.isNotBlank() && salt.isNotBlank()

    override fun toString(): String = "BillingSecretProperties(configured=$configured)"
}
