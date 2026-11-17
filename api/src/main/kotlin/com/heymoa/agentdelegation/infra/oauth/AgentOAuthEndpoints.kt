package com.heymoa.agentdelegation.infra.oauth

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/** 요청이 아니라 설정에서 만듭니다. 프록시 헤더 설정이 틀려도 메타데이터에 내부 주소가 새지 않습니다. */
@Component
class AgentOAuthEndpoints(
    @Value("\${app.api.base-url}") apiBaseUrl: String,
    @Value("\${app.web.base-url}") webBaseUrl: String,
) {
    private val api = apiBaseUrl.trimEnd('/')
    private val web = webBaseUrl.trimEnd('/')

    val issuer: String = api

    val resource: String = "$api/mcp"

    val resourceMetadata: String = "$api$RESOURCE_METADATA_PATH/mcp"

    val webAuthorize: String = "$web/oauth/authorize"

    val webConsent: String = "$web/oauth/consent"

    companion object {
        const val RESOURCE_METADATA_PATH = "/.well-known/oauth-protected-resource"
    }
}
