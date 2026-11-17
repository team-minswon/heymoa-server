package com.heymoa.note.application

import java.time.Duration

interface NoteShareMailRateLimitPort {
    /** [limit] 안이면 true 입니다. 시도를 세므로 되돌리지 않습니다. */
    fun trySend(userId: String, limit: Int, window: Duration): Boolean
}
