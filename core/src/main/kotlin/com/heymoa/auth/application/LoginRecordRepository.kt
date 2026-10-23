package com.heymoa.auth.application

import java.time.Instant

/** 로그인 기록(PRO-69, APP-1382). 사용자 id 와 시각만 둔다. */
interface LoginRecordRepository {
    fun record(userId: String, at: Instant)
}
