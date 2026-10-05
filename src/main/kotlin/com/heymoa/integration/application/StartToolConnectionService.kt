package com.heymoa.integration.application

import com.heymoa.integration.application.dto.ToolConnectionStartResult
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.integration.infra.IntegrationProperties
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.springframework.stereotype.Service
import org.springframework.web.util.UriComponentsBuilder

@Service
class StartToolConnectionService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val oAuthStateHandler: OAuthStateHandler,
    private val properties: IntegrationProperties,
) {
    operator fun invoke(
        workspaceId: String,
        userId: String,
        provider: ToolProvider,
        desktop: Boolean = false,
    ): ToolConnectionStartResult {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val config = properties.provider(provider)
        val issued = if (desktop) {
            oAuthStateHandler.issueDesktop(workspaceId, userId, provider)
        } else {
            oAuthStateHandler.issue(workspaceId, userId, provider)
        }
        val authorizeUrl = UriComponentsBuilder.fromUriString(config.authorizeUri)
            .queryParam("client_id", config.clientId)
            .queryParam("redirect_uri", config.redirectUri)
            .queryParam("response_type", "code")
            .queryParam("scope", config.scopes.joinToString(config.scopeDelimiter))
            .queryParam("state", issued.state)
            .encode()
            .build()
            .toUriString()
        return ToolConnectionStartResult(authorizeUrl, issued.nonce)
    }
}
