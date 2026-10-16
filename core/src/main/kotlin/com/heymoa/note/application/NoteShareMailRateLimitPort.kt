package com.heymoa.note.application

import java.time.Duration

/** 보낸 사람 한 명의 공유 메일 시도를 동시 요청 사이에서도 정확히 셉니다. */
interface NoteShareMailRateLimitPort {
    /** [userId] 의 이번 [window] 칸 시도를 하나 더하고, [limit] 안이면 true 입니다. 시도를 세므로 되돌리지 않습니다. */
    fun trySend(userId: String, limit: Int, window: Duration): Boolean
}
