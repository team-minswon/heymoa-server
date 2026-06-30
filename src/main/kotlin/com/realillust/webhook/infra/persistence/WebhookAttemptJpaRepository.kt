package com.realillust.webhook.infra.persistence

import com.realillust.webhook.domain.WebhookAttempt
import org.springframework.data.jpa.repository.JpaRepository

interface WebhookAttemptJpaRepository : JpaRepository<WebhookAttempt, Long>
