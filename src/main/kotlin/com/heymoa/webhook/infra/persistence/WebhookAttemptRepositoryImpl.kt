package com.heymoa.webhook.infra.persistence

import com.heymoa.webhook.application.WebhookAttemptRepository
import com.heymoa.webhook.domain.WebhookAttempt
import org.springframework.stereotype.Repository

@Repository
class WebhookAttemptRepositoryImpl(private val jpaRepository: WebhookAttemptJpaRepository) : WebhookAttemptRepository {
    override fun save(attempt: WebhookAttempt): WebhookAttempt = jpaRepository.save(attempt)
}
