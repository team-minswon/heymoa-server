package com.heymoa.auth.application

import java.time.Instant

interface UserDataPurgePort {
    /** 정리 대상이면(탈퇴했고 아직 안 끝났으면) 사용자 행을 잠그고 true 입니다. */
    fun lockUnpurged(userId: String): Boolean

    /** 남은 개인 행(채팅 밖)을 지우고 정리 끝 시각을 적습니다. 채팅은 부르는 쪽이 먼저 지웁니다. */
    fun purge(userId: String, now: Instant)

    fun stalled(since: Instant): List<String>

    fun unpurgedCount(): Long

    fun deleteExpiredRecords(loginBefore: Instant, deletedBefore: Instant): RetentionResult

    data class RetentionResult(val loginRecords: Int, val consents: Int, val feedbacks: Int, val reasonDetails: Int)
}
