package com.heymoa.feedback.application

import java.time.Duration

interface FeedbackRateLimitPort {
    /** [userId] 의 이번 [window] 칸 시도를 하나 더하고, [limit] 안이면 true 입니다. 시도를 세므로 되돌리지 않습니다. */
    fun trySubmit(userId: String, limit: Int, window: Duration): Boolean
}
