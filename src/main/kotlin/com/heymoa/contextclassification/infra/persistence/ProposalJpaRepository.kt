package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.Proposal
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalJpaRepository : JpaRepository<Proposal, String>
