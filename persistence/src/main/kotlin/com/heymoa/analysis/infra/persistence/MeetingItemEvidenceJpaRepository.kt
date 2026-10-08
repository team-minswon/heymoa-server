package com.heymoa.analysis.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface MeetingItemEvidenceJpaRepository : JpaRepository<MeetingItemEvidenceEntity, String>
