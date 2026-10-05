package com.heymoa.agentdelegation.infra.oauth

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.server.authorization.JdbcOAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.OAuth2AuthorizationService
import org.springframework.security.oauth2.server.authorization.client.JdbcRegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings

/**
 * 인가 서버의 저장 배선. Boot 의 인가 서버 자동 구성은 `application.yml` 에서 빼 두었다 — 꺼진 상태에서도 서명 키를 만들고
 * 빈을 올려, 「꺼지면 지금과 같다」가 깨진다. 켜졌을 때만 여기서 직접 올린다.
 *
 * 저장은 SAS 의 JDBC 저장소를 그대로 쓴다. 이 이슈에서는 인가 코드·토큰을 발급하지 않아 원문이 저장될 일이 없고,
 * digest 저장과 위임 연결은 토큰이 처음 생기는 APP-886 이 이 저장소를 감싸서 한다.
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
    ): OAuth2AuthorizationService = JdbcOAuth2AuthorizationService(jdbcTemplate, registeredClientRepository)

    @Bean
    fun authorizationServerSettings(endpoints: AgentOAuthEndpoints): AuthorizationServerSettings =
        AuthorizationServerSettings.builder().issuer(endpoints.issuer).build()
}
