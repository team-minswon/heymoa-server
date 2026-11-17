package com.heymoa.notification.application

import java.time.Duration

interface MailUnsubscribeRateLimitPort {
    fun tryAcquire(userId: String, limit: Int, window: Duration): Boolean
}
