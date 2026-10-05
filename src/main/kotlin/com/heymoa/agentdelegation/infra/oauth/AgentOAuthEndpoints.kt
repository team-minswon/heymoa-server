package com.heymoa.agentdelegation.infra.oauth

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/**
 * 인가 서버가 바깥에 알리는 주소. **요청이 아니라 설정에서 만든다** — 프록시 헤더 설정이 틀려도 메타데이터에 내부 주소가
 * 새지 않고, 시험으로 고정할 수 있다.
 */
@Component
class AgentOAuthEndpoints(
    @Value("\${app.api.base-url}") apiBaseUrl: String,
    @Value("\${app.web.base-url}") webBaseUrl: String,
) {
    private val api = apiBaseUrl.trimEnd('/')
    private val web = webBaseUrl.trimEnd('/')

    val issuer: String = api

    /** 토큰의 대상(RFC 8707 `resource`)이자 보호 리소스 메타데이터의 `resource`. */
    val resource: String = "$api/mcp"

    val resourceMetadata: String = "$api$RESOURCE_METADATA_PATH/mcp"

    /** 로그인 안 된 인가 요청을 보낼 web 입구. web 이 로그인을 확인한 뒤 같은 쿼리로 server 인가 요청에 돌려보낸다(APP-888). */
    val webAuthorize: String = "$web/oauth/authorize"

    /** 동의 화면(APP-888). SAS 가 `client_id`·`scope`·`state` 를 붙여 보낸다. */
    val webConsent: String = "$web/oauth/consent"

    companion object {
        const val SCOPE = "mcp:read"
        const val RESOURCE_METADATA_PATH = "/.well-known/oauth-protected-resource"
    }
}
