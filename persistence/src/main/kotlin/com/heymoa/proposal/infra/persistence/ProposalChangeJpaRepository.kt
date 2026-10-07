package com.heymoa.proposal.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface ProposalChangeJpaRepository : JpaRepository<ProposalChangeEntity, Long>
