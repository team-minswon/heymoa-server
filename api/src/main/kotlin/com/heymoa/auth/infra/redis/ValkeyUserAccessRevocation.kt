package com.heymoa.auth.infra.redis

import com.heymoa.auth.application.UserAccessRevocationPort
import com.heymoa.shared.domain.UserAccessRevocation
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class ValkeyUserAccessRevocation(
    private val redis: StringRedisTemplate,
    private val users: UserRepository,
    authProperties: AuthProperties,
) : UserAccessRevocationPort {
    private val log = LoggerFactory.getLogger(javaClass)

    private val revokedTtl: Duration = authProperties.accessToken.ttl.plus(Duration.ofMinutes(1))

    @Volatile
    private var bypassUntil: Long? = null

    override fun isRevoked(userId: String): Boolean {
        if (bypassUntil?.let { it - System.nanoTime() > 0 } == true) return !users.isActive(userId)
        val key = key(userId)
        val cached = try {
            redis.opsForValue().get(key)
        } catch (e: Exception) {
            bypassUntil = System.nanoTime() + BYPASS.toNanos()
            log.warn("접근 차단 판정 캐시 읽기 실패: userId={}, exception={}", userId, e.javaClass.simpleName)
            return !users.isActive(userId)
        }
        when (cached) {
            ACTIVE -> return false
            REVOKED -> return true
        }
        val active = users.isActive(userId)
        try {
            redis.opsForValue().setIfAbsent(
                key,
                if (active) ACTIVE else REVOKED,
                if (active) ACTIVE_TTL else revokedTtl,
            )
        } catch (e: Exception) {
            log.warn("접근 차단 판정 캐시 쓰기 실패: userId={}, exception={}", userId, e.javaClass.simpleName)
        }
        return !active
    }

    override fun revoke(userId: String) {
        try {
            redis.opsForValue().set(key(userId), REVOKED, revokedTtl)
            redis.convertAndSend(UserAccessRevocation.CHANNEL, userId)
            log.info("접근 차단 알림 발행 완료: userId={}", userId)
        } catch (e: Exception) {
            log.warn("접근 차단 알림 발행 실패: userId={}, exception={}", userId, e.javaClass.simpleName)
        }
    }

    private fun key(userId: String) = "$KEY_PREFIX$userId"

    private companion object {
        const val KEY_PREFIX = "heymoa:auth:user-state:"
        const val ACTIVE = "active"
        const val REVOKED = "revoked"
        val ACTIVE_TTL: Duration = Duration.ofMinutes(5)

        val BYPASS: Duration = Duration.ofSeconds(10)
    }
}
