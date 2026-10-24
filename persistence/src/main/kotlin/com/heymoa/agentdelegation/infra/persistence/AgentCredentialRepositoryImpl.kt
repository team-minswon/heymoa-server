package com.heymoa.agentdelegation.infra.persistence

import com.heymoa.agentdelegation.application.AgentCredentialRepository
import com.heymoa.agentdelegation.domain.AgentCredential
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class AgentCredentialRepositoryImpl(
    private val jpaRepository: AgentCredentialJpaRepository,
    private val jdbc: NamedParameterJdbcTemplate,
) : AgentCredentialRepository {
    override fun save(credential: AgentCredential): AgentCredential =
        jpaRepository.save(AgentCredentialEntity.from(credential)).toDomain()

    override fun findByTokenDigest(tokenDigest: String): AgentCredential? =
        jpaRepository.findByTokenDigest(tokenDigest)?.toDomain()

    override fun findByOauthAuthorizationId(authorizationId: String): AgentCredential? =
        jpaRepository.findByOauthAuthorizationId(authorizationId)?.toDomain()

    /** 인가 기록은 자격이 가리키므로 자격보다 먼저 지운다. SAS 표는 엔티티가 없어 JDBC 로 지운다. */
    override fun deleteByDelegationIds(delegationIds: Collection<String>): Int {
        if (delegationIds.isEmpty()) return 0
        val ids = mapOf("ids" to delegationIds)
        val authorizations =
            "SELECT oauth_authorization_id FROM agent_credentials WHERE delegation_id IN (:ids) AND oauth_authorization_id IS NOT NULL"
        jdbc.update("DELETE FROM agent_oauth_retired_refresh_tokens WHERE authorization_id IN ($authorizations)", ids)
        jdbc.update("DELETE FROM oauth2_authorization WHERE id IN ($authorizations)", ids)
        return jdbc.update("DELETE FROM agent_credentials WHERE delegation_id IN (:ids)", ids)
    }
}
