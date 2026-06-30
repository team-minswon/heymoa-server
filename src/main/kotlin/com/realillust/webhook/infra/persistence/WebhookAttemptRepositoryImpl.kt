package com.realillust.webhook.infra.persistence

import com.realillust.webhook.application.WebhookAttemptRepository
import com.realillust.webhook.domain.WebhookAttempt
import org.springframework.stereotype.Repository

@Repository
class WebhookAttemptRepositoryImpl(
    private val jpaRepository: WebhookAttemptJpaRepository
) : WebhookAttemptRepository {
    override fun save(attempt: WebhookAttempt): WebhookAttempt {
        return jpaRepository.save(attempt)
    }
}
