package com.heymoa.agentdelegation.domain

class AgentCredential private constructor(
    val id: String?,
    val delegationId: String,
    val kind: AgentCredentialKind,
    val tokenDigest: String?,
    val tokenHint: String?,
    val oauthRegisteredClientId: String?,
    val oauthAuthorizationId: String?,
) {
    companion object {
        fun personalToken(delegationId: String, tokenDigest: String, tokenHint: String): AgentCredential =
            AgentCredential(null, delegationId, AgentCredentialKind.PERSONAL_TOKEN, tokenDigest, tokenHint, null, null)

        fun oauth(delegationId: String, registeredClientId: String, authorizationId: String): AgentCredential =
            AgentCredential(
                null,
                delegationId,
                AgentCredentialKind.OAUTH,
                null,
                null,
                registeredClientId,
                authorizationId,
            )

        fun restore(
            id: String,
            delegationId: String,
            kind: AgentCredentialKind,
            tokenDigest: String?,
            tokenHint: String?,
            oauthRegisteredClientId: String?,
            oauthAuthorizationId: String?,
        ): AgentCredential = AgentCredential(
            id,
            delegationId,
            kind,
            tokenDigest,
            tokenHint,
            oauthRegisteredClientId,
            oauthAuthorizationId,
        )
    }
}

enum class AgentCredentialKind { PERSONAL_TOKEN, OAUTH }
