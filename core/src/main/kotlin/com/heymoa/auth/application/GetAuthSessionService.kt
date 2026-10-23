package com.heymoa.auth.application

import com.heymoa.auth.application.dto.AuthSessionResult
import com.heymoa.user.application.UserDao
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.security.oauth2.jwt.JwtValidationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAuthSessionService(private val jwtDecoder: JwtDecoder, private val userDao: UserDao) {
    @Transactional(readOnly = true)
    operator fun invoke(accessToken: String?, refreshToken: String?): AuthSessionResult {
        val token = accessToken?.takeIf { it.isNotBlank() } ?: return unauthenticated(refreshToken)
        val jwt = try {
            jwtDecoder.decode(token)
        } catch (e: BadJwtException) {
            // 없거나 탈퇴한 사용자의 토큰은 refresh 로 되살릴 것이 없다(PRO-69)
            val revoked = e is JwtValidationException &&
                e.errors.all { it.errorCode == UserAccessRevocationPort.REVOKED_ERROR_CODE }
            return if (revoked) AuthSessionResult.Anonymous else unauthenticated(refreshToken)
        }
        val userId = jwt.subject?.takeIf { it.isNotBlank() } ?: return unauthenticated(refreshToken)
        val user = userDao.findCurrentUserInfo(userId) ?: return AuthSessionResult.Anonymous
        return AuthSessionResult.Authenticated(user)
    }

    private fun unauthenticated(refreshToken: String?): AuthSessionResult =
        if (refreshToken.isNullOrBlank()) AuthSessionResult.Anonymous else AuthSessionResult.RefreshRequired
}
