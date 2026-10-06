package com.heymoa.agentdelegation.infra.oauth

import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings

/**
 * 등록 클라이언트 저장소를 감싸, 읽은 클라이언트의 토큰 설정에서 refresh 교체를 켠다(APP-887).
 *
 * SAS 의 갱신 처리는 등록 클라이언트 설정 `reuseRefreshTokens` 가 거짓일 때만 refresh 를 바꾸는데, 기본값이 참이라
 * 자체 등록된 클라이언트는 같은 refresh 를 계속 쓴다. 공개 클라이언트의 refresh 는 쓸 때마다 바꿔야 하므로(MCP 사양)
 * 등록 설정이 아니라 서버가 정한다 — 토큰 형식·수명을 등록 설정과 상관없이 정하는 것([AgentOAuthTokenGenerator])과
 * 같다. 저장된 행은 바꾸지 않아, 885·886 기간 등록도 마이그레이션 없이 교체된다.
 */
class AgentOAuthRegisteredClients(private val delegate: RegisteredClientRepository) : RegisteredClientRepository {
    override fun save(registeredClient: RegisteredClient) = delegate.save(registeredClient)

    override fun findById(id: String): RegisteredClient? = delegate.findById(id)?.let(::rotatingRefreshTokens)

    override fun findByClientId(clientId: String): RegisteredClient? =
        delegate.findByClientId(clientId)?.let(::rotatingRefreshTokens)

    private fun rotatingRefreshTokens(client: RegisteredClient): RegisteredClient = RegisteredClient.from(client)
        .tokenSettings(TokenSettings.withSettings(client.tokenSettings.settings).reuseRefreshTokens(false).build())
        .build()
}
