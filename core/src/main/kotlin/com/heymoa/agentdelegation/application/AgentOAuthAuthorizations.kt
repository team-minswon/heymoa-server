package com.heymoa.agentdelegation.application

import java.time.Instant

interface AgentOAuthAuthorizations {
    fun findPendingConsent(state: String, userId: String): PendingAgentOAuthConsent?

    fun approve(consent: PendingAgentOAuthConsent, userId: String, scopes: Set<String>): String

    fun deny(consent: PendingAgentOAuthConsent, userId: String): String

    /** 토큰이 [now] 에 만료됐거나 무효로 표시됐으면(코드 재사용) null 입니다. 위임이 살았는지는 여기서 보지 않습니다. */
    fun findActiveAccessToken(accessToken: String, now: Instant): ActiveOAuthAccessToken?
}

/** [scopes] 는 refresh 때 클라이언트가 좁힐 수 있어(RFC 6749 §6) 위임이 허락한 범위보다 좁을 수 있습니다. */
data class ActiveOAuthAccessToken(val authorizationId: String, val scopes: Set<String>)

data class PendingAgentOAuthConsent(
    val state: String,
    val authorizationId: String,
    val registeredClientId: String,
    val clientId: String,
    val clientName: String,
    val redirectHost: String,
    val scopes: Set<String>,
)
