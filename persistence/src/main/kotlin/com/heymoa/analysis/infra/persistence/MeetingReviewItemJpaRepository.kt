package com.heymoa.analysis.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository

interface MeetingReviewItemJpaRepository : JpaRepository<MeetingReviewItemEntity, String>
