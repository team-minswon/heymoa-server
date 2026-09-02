package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.domain.ProposalChange
import org.springframework.data.jpa.repository.JpaRepository

interface ProposalChangeJpaRepository : JpaRepository<ProposalChange, Long>
