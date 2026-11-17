package com.heymoa.agentdelegation.infra.oauth

import org.springframework.security.oauth2.server.authorization.client.RegisteredClient
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings

/**
 * 읽은 클라이언트의 refresh 교체를 켭니다. SAS 는 `reuseRefreshTokens` 가 거짓일 때만 refresh 를 바꾸는데 기본값이 참이라,
 * 자체 등록 클라이언트는 같은 refresh 를 계속 씁니다(MCP 사양은 공개 클라이언트 refresh 교체를 요구합니다).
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
