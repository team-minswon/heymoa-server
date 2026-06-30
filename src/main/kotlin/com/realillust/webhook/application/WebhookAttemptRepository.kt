package com.realillust.webhook.application

import com.realillust.webhook.domain.WebhookAttempt

interface WebhookAttemptRepository {
    fun save(attempt: WebhookAttempt): WebhookAttempt
}
