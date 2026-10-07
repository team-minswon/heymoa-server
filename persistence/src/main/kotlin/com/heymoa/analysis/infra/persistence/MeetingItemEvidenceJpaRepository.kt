package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingItemEvidence
import org.springframework.data.jpa.repository.JpaRepository

interface MeetingItemEvidenceJpaRepository : JpaRepository<MeetingItemEvidence, String>
