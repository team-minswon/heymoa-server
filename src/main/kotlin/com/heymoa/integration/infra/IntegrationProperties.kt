package com.heymoa.integration.infra

import com.heymoa.integration.domain.ToolProvider
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "integration")
data class IntegrationProperties(
    val encryption: EncryptionProperties,
    val state: StateProperties,
    val webRedirectUri: String,
    val providers: Map<ToolProvider, ProviderProperties>,
) {
    data class EncryptionProperties(val key: String, val salt: String)

    data class StateProperties(val key: String)

    data class ProviderProperties(
        val clientId: String,
        val clientSecret: String,
        val authorizeUri: String,
        val tokenUri: String,
        val scopes: List<String>,
        val redirectUri: String,
        // provider별 scope 구분자. GitHub 등 표준은 공백, Linear는 콤마를 요구한다.
        val scopeDelimiter: String = " ",
    )

    fun provider(provider: ToolProvider): ProviderProperties =
        providers[provider] ?: throw IllegalStateException("$provider provider 설정이 없습니다.")
}
