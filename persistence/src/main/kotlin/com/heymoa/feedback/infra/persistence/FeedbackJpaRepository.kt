package com.heymoa.feedback.infra.persistence

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository

interface FeedbackJpaRepository : JpaRepository<FeedbackEntity, String> {
    fun findByUserIdOrderByIdDesc(userId: String, pageable: Pageable): List<FeedbackEntity>
}
