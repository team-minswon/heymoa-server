package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.ToolCredentialsResult
import com.heymoa.integration.application.GetToolAccessTokenHandler
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Component

/** 유저가 연동한 도구들의 단기 access token을 provider별로 모은다(APP-68 발급 핸들러 소비). */
@Component
class ToolCredentialsHandler(private val getToolAccessTokenHandler: GetToolAccessTokenHandler) {
    fun build(userId: String): ToolCredentialsResult {
        val credentials = ToolProvider.entries.mapNotNull { provider ->
            getToolAccessTokenHandler.invoke(userId, provider)?.let { credentialKey(provider) to it }
        }.toMap()
        return ToolCredentialsResult(credentials)
    }

    private fun credentialKey(provider: ToolProvider): String = provider.name.lowercase()
}
