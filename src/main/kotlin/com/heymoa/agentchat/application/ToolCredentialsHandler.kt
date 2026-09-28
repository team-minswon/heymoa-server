package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.integration.application.GetToolAccessTokenHandler
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Component

/** 워크스페이스에 연동된 도구들의 단기 access token 을 provider 별로 모은다. 멤버십은 부르는 쪽이 이미 확인했다. */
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
