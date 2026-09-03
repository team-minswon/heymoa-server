package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.ProposalChange
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalChangeJpaRepository : JpaRepository<ProposalChange, Long>
