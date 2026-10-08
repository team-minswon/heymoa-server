package com.heymoa.proposal.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface ProposalCitationJpaRepository : JpaRepository<ProposalCitationEntity, String> {
    fun existsByKey(key: ProposalCitationKeyColumns): Boolean
}
