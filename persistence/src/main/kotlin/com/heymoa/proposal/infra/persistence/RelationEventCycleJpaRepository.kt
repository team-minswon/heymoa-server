package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.domain.RelationEventCycle
import org.springframework.data.jpa.repository.JpaRepository

interface RelationEventCycleJpaRepository : JpaRepository<RelationEventCycle, RelationEventCycle.Id>
