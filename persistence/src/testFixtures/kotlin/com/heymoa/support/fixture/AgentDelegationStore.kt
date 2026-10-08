package com.heymoa.support.fixture

import com.heymoa.agentdelegation.domain.AgentCredential
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationUsage
import com.heymoa.agentdelegation.infra.persistence.AgentCredentialJpaRepository
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationJpaRepository
import com.heymoa.agentdelegation.infra.persistence.AgentDelegationUsageJpaRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 확인 코드가 위임·자격·사용 내역을 읽는 자리다(APP-999). 세 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지 않고
 * 영속 저장소의 엔티티를 모델로 옮겨 돌려준다 — 포트에 없는 목록 조회만 여기 있다. `findById` 가 [Optional] 인 것은 옛 저장소와
 * 같은 모양으로 읽히게 하려는 것이다.
 */
@Component
class AgentDelegationStore(
    private val delegationJpaRepository: AgentDelegationJpaRepository,
    private val credentialJpaRepository: AgentCredentialJpaRepository,
    private val usageJpaRepository: AgentDelegationUsageJpaRepository,
) {
    fun findAllDelegations(): List<AgentDelegation> = delegationJpaRepository.findAll().map { it.toDomain() }

    fun findDelegationById(id: String): Optional<AgentDelegation> =
        delegationJpaRepository.findById(id).map { it.toDomain() }

    fun findDelegationByIdOrNull(id: String): AgentDelegation? = delegationJpaRepository.findByIdOrNull(id)?.toDomain()

    fun findAllCredentials(): List<AgentCredential> = credentialJpaRepository.findAll().map { it.toDomain() }

    fun findCredentialByTokenDigest(digest: String): AgentCredential? =
        credentialJpaRepository.findByTokenDigest(digest)?.toDomain()

    fun findCredentialByOauthAuthorizationId(authorizationId: String): AgentCredential? =
        credentialJpaRepository.findByOauthAuthorizationId(authorizationId)?.toDomain()

    fun findAllUsages(): List<AgentDelegationUsage> = usageJpaRepository.findAll().map { it.toDomain() }
}
