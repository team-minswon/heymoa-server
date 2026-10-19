package com.heymoa.feedback.application

import java.time.Duration

/** 사용자 한 명의 문의 접수 시도를 동시 요청 사이에서도 정확히 센다. */
interface FeedbackRateLimitPort {
    /** [userId] 의 이번 [window] 칸 시도를 하나 더하고, [limit] 안이면 true 다. 시도를 세므로 되돌리지 않는다. */
    fun trySubmit(userId: String, limit: Int, window: Duration): Boolean
}
