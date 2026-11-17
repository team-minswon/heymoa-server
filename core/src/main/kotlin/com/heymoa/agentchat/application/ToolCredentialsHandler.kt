package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.integration.application.GetToolAccessTokenHandler
import com.heymoa.shared.domain.ToolProvider
import org.springframework.stereotype.Component

@Component
class ToolCredentialsHandler(private val getToolAccessTokenHandler: GetToolAccessTokenHandler) {
    fun buildForWorkspace(workspaceId: String): ToolCredentialsResult {
        val credentials = ToolProvider.entries.mapNotNull { provider ->
            getToolAccessTokenHandler.invoke(workspaceId, provider)?.let { credentialKey(provider) to it }
        }.toMap()
        return ToolCredentialsResult(credentials)
    }

    private fun credentialKey(provider: ToolProvider): String = provider.name.lowercase()
}
