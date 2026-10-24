package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentCredential

interface AgentCredentialRepository {
    fun save(credential: AgentCredential): AgentCredential

    fun findByTokenDigest(tokenDigest: String): AgentCredential?

    /** OAuth 자격을 SAS 인가 기록 id 로 찾는다(APP-886). */
    fun findByOauthAuthorizationId(authorizationId: String): AgentCredential?

    /**
     * 위임들의 자격과, OAuth 자격이면 그 SAS 인가 기록(토큰)·바뀐 refresh 를 지운다(APP-1420). 위임 행과 사용 내역은 남는다 — 회수한
     * 위임의 기록이다. 지운 자격 수를 돌려준다.
     */
    fun deleteByDelegationIds(delegationIds: Collection<String>): Int
}
