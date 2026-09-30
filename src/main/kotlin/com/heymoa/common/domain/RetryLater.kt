package com.heymoa.common.domain

/** 거절이 「지금은 안 되지만 잠시 뒤엔 된다」일 때. 응답에 `Retry-After` 로 실린다. */
interface RetryLater {
    val retryAfterSeconds: Int
}
