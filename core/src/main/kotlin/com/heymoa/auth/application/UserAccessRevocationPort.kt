package com.heymoa.auth.application

/**
 * 탈퇴한 사용자의 접근을 끊는 한 곳(PRO-69, APP-1378). 접근 토큰(30분, 상태 없음)의 검증이 요청마다 [isRevoked] 를 묻고, 탈퇴가
 * 커밋된 뒤 [revoke] 가 판정 캐시를 바로 고치고 실시간 연결을 모든 인스턴스에서 닫게 한다.
 */
interface UserAccessRevocationPort {
    /** 탈퇴했거나 없는 사용자면 true. 정본은 `users.deleted_at` 이고 캐시는 짧다. */
    fun isRevoked(userId: String): Boolean

    /** 탈퇴 커밋 뒤에 부른다. 실패해도 던지지 않는다 — 판정 정본은 DB 라 캐시가 늦어도 짧은 수명 안에 맞춰진다. */
    fun revoke(userId: String)

    companion object {
        /** 토큰 검증이 끊긴 사용자를 거절할 때 쓰는 오류 코드. 세션 조회가 이것을 보고 refresh 를 권하지 않는다. */
        const val REVOKED_ERROR_CODE = "user_revoked"
    }
}
