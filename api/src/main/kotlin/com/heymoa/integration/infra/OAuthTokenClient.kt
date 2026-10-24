package com.heymoa.integration.infra

import com.heymoa.integration.application.OAuthTokenPort
import com.heymoa.integration.application.dto.TokenResponse
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.infra.IntegrationProperties
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import org.springframework.util.LinkedMultiValueMap
import org.springframework.web.client.HttpClientErrorException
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

    /**
     * provider 가 refresh grant 를 4xx(`invalid_grant` 등)로 거절하면 refresh token 이 폐기된 것이라 재연동만이 답이다 —
     * 재인증 예외로 바꾼다. 429·5xx·네트워크 실패는 일시 오류라 [OAuthExchangeException] 그대로 둔다.
     */
    override fun refreshAccessToken(provider: ToolProvider, refreshToken: String): TokenResponse {
        val config = properties.provider(provider)
        val form = LinkedMultiValueMap<String, String>().apply {
            add("grant_type", "refresh_token")
            add("refresh_token", refreshToken)
            add("client_id", config.clientId)
            add("client_secret", config.clientSecret)
        }
        return try {
            post(config.tokenUri, form, provider)
        } catch (e: OAuthExchangeException) {
            val rejected = e.cause as? HttpClientErrorException
            if (rejected == null || rejected.statusCode.value() == HttpStatus.TOO_MANY_REQUESTS.value()) throw e
            throw OAuthRefreshRequiredException("$provider 연동의 재인증이 필요합니다.", e)
        }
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
