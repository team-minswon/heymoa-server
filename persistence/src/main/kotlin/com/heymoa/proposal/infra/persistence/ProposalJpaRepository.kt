package com.heymoa.proposal.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface ProposalJpaRepository : JpaRepository<ProposalEntity, String>
