package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingItem
import org.springframework.data.jpa.repository.JpaRepository

interface MeetingItemJpaRepository : JpaRepository<MeetingItem, String>
