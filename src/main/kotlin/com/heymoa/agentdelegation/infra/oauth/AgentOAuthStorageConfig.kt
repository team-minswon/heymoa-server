package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings

/**
 * 인가 서버의 저장 배선. Boot 의 인가 서버 자동 구성은 `application.yml` 에서 빼 두었다 — 꺼진 상태에서도 서명 키를 만들고
 * 빈을 올려, 「꺼지면 지금과 같다」가 깨진다. 켜졌을 때만 여기서 직접 올린다.
 *
 * 저장은 SAS 의 JDBC 저장소를 쓰되, 인가 기록은 코드·토큰을 digest 로만 남기도록 감싼다([DigestOAuth2AuthorizationService],
 * APP-886). 동의는 기억하지 않는다.
 */
@Configuration
@ConditionalOnBooleanProperty("agent-oauth.enabled")
class AgentOAuthStorageConfig {
    @Bean
    fun registeredClientRepository(jdbcTemplate: JdbcTemplate): RegisteredClientRepository =
        JdbcRegisteredClientRepository(jdbcTemplate)

    @Bean
    fun oauth2AuthorizationService(
        jdbcTemplate: JdbcTemplate,
        registeredClientRepository: RegisteredClientRepository,
        tokenCodec: AgentTokenCodec,
    ): OAuth2AuthorizationService = DigestOAuth2AuthorizationService(
        JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository),
        tokenCodec,
    )

    /**
     * 동의를 기억하지 않는다(APP-886). 기억하면 같은 에이전트의 다음 인가 요청이 동의 화면을 건너뛰어, 워크스페이스를 고르지
     * 않은 채 코드가 나간다. SAS 기본(메모리)을 두면 태스크마다 다른 기억이 쌓이므로 아무것도 저장하지 않는 것으로 둔다.
     * 건너뛰지 않는 판정 자체는 [com.heymoa.agentdelegation.presentation.oauth.AgentOAuthSecurityConfig] 가 정한다.
     */
    @Bean
    fun oauth2AuthorizationConsentService(): OAuth2AuthorizationConsentService =
        object : OAuth2AuthorizationConsentService {
            override fun save(authorizationConsent: OAuth2AuthorizationConsent) = Unit

            override fun remove(authorizationConsent: OAuth2AuthorizationConsent) = Unit

            override fun findById(registeredClientId: String, principalName: String): OAuth2AuthorizationConsent? = null
        }

    @Bean
    fun authorizationServerSettings(endpoints: AgentOAuthEndpoints): AuthorizationServerSettings =
        AuthorizationServerSettings.builder().issuer(endpoints.issuer).build()
}
