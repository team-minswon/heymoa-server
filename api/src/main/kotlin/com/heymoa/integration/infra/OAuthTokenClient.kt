package com.heymoa.integration.infra

import com.heymoa.integration.application.OAuthTokenPort
import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.IntegrationProperties
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException

/** provider(Linear/GitHub) OAuth2 token endpoint로 authorization-code 교환·refresh grant를 수행한다. */
@Component
class OAuthTokenClient(restClientBuilder: RestClient.Builder, private val properties: IntegrationProperties) :
    OAuthTokenPort {
    private val restClient = restClientBuilder.build()

    override fun exchangeAuthorizationCode(provider: ToolProvider, code: String): TokenResponse {
        val config = properties.provider(provider)
        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "authorization_code")
            add("code", code)
            add("client_id", config.clientId)
            add("client_secret", config.clientSecret)
            add("redirect_uri", config.redirectUri)
        }
        return post(config.tokenUri, form, provider)
    }

    override fun refreshAccessToken(provider: ToolProvider, refreshToken: String): TokenResponse {
        val config = properties.provider(provider)
        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "refresh_token")
            add("refresh_token", refreshToken)
            add("client_id", config.clientId)
            add("client_secret", config.clientSecret)
        }
        return post(config.tokenUri, form, provider)
    }

    private fun post(
        tokenUri: String,
        form: LinkedMultiValueMap<String, String>,
        provider: ToolProvider,
    ): TokenResponse = try {
        restClient.post()
            .uri(tokenUri)
            .accept(MediaType.APPLICATION_JSON)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(form)
            .retrieve()
            .body(TokenResponse::class.java)
            ?: throw OAuthExchangeException("$provider 토큰 응답이 비어 있습니다.")
    } catch (e: RestClientException) {
        throw OAuthExchangeException("$provider 토큰 교환에 실패했습니다.", e)
    }
}
