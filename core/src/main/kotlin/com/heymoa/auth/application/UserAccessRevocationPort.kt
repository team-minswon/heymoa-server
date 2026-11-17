package com.heymoa.auth.application

interface UserAccessRevocationPort {
    /** 탈퇴했거나 없는 사용자면 true 입니다. */
    fun isRevoked(userId: String): Boolean

    /** 탈퇴 커밋 뒤에 부릅니다. 실패해도 던지지 않습니다. */
    fun revoke(userId: String)

    companion object {
        const val REVOKED_ERROR_CODE = "user_revoked"
    }
}
