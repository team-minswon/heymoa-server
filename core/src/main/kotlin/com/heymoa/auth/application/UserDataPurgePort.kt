package com.heymoa.auth.application

import java.time.Instant

/**
 * 탈퇴한 사용자의 개인 데이터를 여러 도메인 표에서 지우고, 정한 기간이 지난 기록을 지운다(PRO-69, APP-1382). 영속 모듈이 표 이름으로
 * 한다. 무엇을 지우고 무엇을 남기는지는 구현의 KDoc 이 정본이다.
 */
interface UserDataPurgePort {
    /** 정리 대상이면(탈퇴했고 아직 안 끝났으면) 사용자 행을 잠그고 true. */
    fun lockUnpurged(userId: String): Boolean

    fun chatIds(userId: String): List<String>

    /** 남은 개인 행을 지우고 정리 끝 시각을 적는다. */
    fun purge(userId: String, now: Instant)

    /** [since] 전에 탈퇴했는데 정리가 안 끝났고 진행 중인 USER_DELETED 행도 없는 사용자. */
    fun stalled(since: Instant): List<String>

    fun unpurgedCount(): Long

    /** 보관 기간이 지난 기록을 지운다: 로그인 기록([loginBefore] 전), 탈퇴([deletedBefore] 전)한 사람의 동의·문의 기록. */
    fun deleteExpiredRecords(loginBefore: Instant, deletedBefore: Instant): RetentionResult

    data class RetentionResult(val loginRecords: Int, val consents: Int, val feedbacks: Int)
}
