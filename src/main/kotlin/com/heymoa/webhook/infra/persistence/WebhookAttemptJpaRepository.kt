package com.heymoa.webhook.infra.persistence

import com.heymoa.webhook.domain.WebhookAttempt
import org.springframework.data.jpa.repository.JpaRepository

interface WebhookAttemptJpaRepository : JpaRepository<WebhookAttempt, Long>
