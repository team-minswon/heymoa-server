package com.heymoa.note.application

import java.time.Duration

/** 공유 메일의 두 한도 — 보낸 사람의 시간당 횟수와 회의록 하나의 받는 사람 누계 — 를 동시 요청 사이에서도 넘지 않게 셉니다. */
interface NoteShareMailQuotaPort {
    /** [userId] 의 이번 [window] 칸 시도를 하나 더하고, [limit] 안이면 true 입니다. 시도를 세므로 되돌리지 않습니다. */
    fun trySend(userId: String, limit: Int, window: Duration): Boolean

    /** [count] 명을 더해도 [limit] 안이면 더하고 true, 넘으면 남기지 않고 false 입니다. */
    fun reserve(noteId: String, count: Int, limit: Int): Boolean

    /** [reserve] 로 더했지만 접수가 끝나지 못한 [count] 명을 되돌립니다. */
    fun release(noteId: String, count: Int)
}
