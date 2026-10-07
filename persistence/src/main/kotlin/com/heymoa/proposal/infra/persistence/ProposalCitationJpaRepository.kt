package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.ProposalCitationKey
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalCitationJpaRepository : JpaRepository<ProposalCitation, String> {
    fun existsByKey(key: ProposalCitationKey): Boolean
}
