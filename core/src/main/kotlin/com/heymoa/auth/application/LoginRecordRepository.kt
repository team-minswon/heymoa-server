package com.heymoa.auth.application

import java.time.Instant

interface LoginRecordRepository {
    fun record(userId: String, at: Instant)
}
