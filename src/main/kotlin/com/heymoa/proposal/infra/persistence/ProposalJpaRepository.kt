package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.Proposal
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalJpaRepository : JpaRepository<Proposal, String>
