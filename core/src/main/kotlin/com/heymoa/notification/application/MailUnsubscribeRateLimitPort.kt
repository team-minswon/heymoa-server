package com.heymoa.notification.application

import java.time.Duration

/** 수신거부 요청을 사용자마다 [window] 안에 [limit] 번까지 받는다. 넘으면 false. 구현은 api 의 Valkey `INCR` 이다. */
interface MailUnsubscribeRateLimitPort {
    fun tryAcquire(userId: String, limit: Int, window: Duration): Boolean
}
