package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredential

interface AgentCredentialRepository {
    fun save(credential: AgentCredential): AgentCredential

    fun findByTokenDigest(tokenDigest: String): AgentCredential?

    /** OAuth 자격을 SAS 인가 기록 id 로 찾는다(APP-886). */
    fun findByOauthAuthorizationId(authorizationId: String): AgentCredential?
}
