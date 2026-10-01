package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredential

interface AgentCredentialRepository {
    fun save(credential: AgentCredential): AgentCredential

    fun findByTokenDigest(tokenDigest: String): AgentCredential?
}
