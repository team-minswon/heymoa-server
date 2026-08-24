package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingItemSourceCandidate
import org.springframework.data.jpa.repository.JpaRepository

interface MeetingItemSourceCandidateJpaRepository : JpaRepository<MeetingItemSourceCandidate, String>
