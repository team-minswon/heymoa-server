package com.heymoa.note.application

/** 회의록 하나를 받은 사람 수의 누계입니다. 동시 요청 사이에서도 [limit] 을 넘지 않습니다. */
interface NoteShareMailQuotaPort {
    /** [count] 명을 더해도 [limit] 안이면 더하고 true, 넘으면 남기지 않고 false 입니다. */
    fun reserve(noteId: String, count: Int, limit: Int): Boolean
}
