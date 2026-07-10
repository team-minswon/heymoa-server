package com.heymoa.webhook.application

import com.heymoa.webhook.domain.WebhookAttempt

interface WebhookAttemptRepository {
    fun save(attempt: WebhookAttempt): WebhookAttempt
}
