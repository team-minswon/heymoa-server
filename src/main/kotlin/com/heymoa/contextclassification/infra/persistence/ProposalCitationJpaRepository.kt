package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.ProposalCitation
import com.heymoa.contextclassification.domain.ProposalCitationKey
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalCitationJpaRepository : JpaRepository<ProposalCitation, String> {
    fun existsByKey(key: ProposalCitationKey): Boolean
}
