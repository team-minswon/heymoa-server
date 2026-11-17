package com.heymoa.agentdelegation.infra.oauth

import com.heymoa.agentdelegation.application.AgentTokenCodec
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsent
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationConsentService
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings

/** Boot 의 인가 서버 자동 구성은 `application.yml` 에서 뺐습니다. 꺼진 상태에서도 서명 키를 만들고 빈을 올리기 때문입니다. */
@Configuration
class AgentOAuthStorageConfig {
    @Bean
    fun registeredClientRepository(jdbcTemplate: JdbcTemplate): RegisteredClientRepository =
        AgentOAuthRegisteredClients(JdbcRegisteredClientRepository(jdbcTemplate))

    @Bean
    fun oauth2AuthorizationService(
        jdbcTemplate: JdbcTemplate,
        registeredClientRepository: RegisteredClientRepository,
        tokenCodec: AgentTokenCodec,
    ): DigestOAuth2AuthorizationStore = DigestOAuth2AuthorizationStore(
        JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository),
        tokenCodec,
    )

    /** 동의를 기억하지 않습니다. 기억하면 다음 인가 요청이 동의 화면을 건너뛰어 워크스페이스를 고르지 않은 채 코드가 나갑니다. */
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
