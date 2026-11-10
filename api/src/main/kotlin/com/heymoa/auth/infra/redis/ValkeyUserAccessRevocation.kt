package com.heymoa.auth.infra.redis

import com.heymoa.auth.application.UserAccessRevocationPort
import com.heymoa.shared.domain.UserAccessRevocation
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.user.application.UserRepository
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 접근 토큰 검증이 요청마다 묻는 「탈퇴한 사용자인가」(PRO-69, APP-1378). 정본은 `users.deleted_at` 이고 Valkey 에 판정을 짧게 둔다.
 *
 * - 캐시를 채울 때는 `SET NX` 다. 탈퇴 커밋 전에 DB 를 읽은 요청이 「활성」을 늦게 써도, 탈퇴가 먼저 쓴 「끊김」을 덮지 못한다
 * - 탈퇴는 커밋 뒤 「끊김」을 덮어쓰고 같은 채널로 모든 인스턴스에 알린다(SSE·WebSocket 이 그 사용자의 연결을 닫는다)
 * - Valkey 가 안 닿으면 DB 를 바로 읽는다. 판정을 틀리게 하지 않고, 실패한 뒤 잠깐은 Valkey 를 묻지 않아 요청이 시한만큼 밀리지 않는다
 *
 * ponytail: 탈퇴 직후 Valkey 쓰기가 실패하면 그 전에 채운 「활성」이 [ACTIVE_TTL] 동안 남는다. 그 사이에도 refresh·세션 발급은
 * DB 로 거절된다. 더 좁혀야 하면 활성 판정 TTL 을 줄인다.
 */
@Component
class ValkeyUserAccessRevocation(
    private val redis: StringRedisTemplate,
    private val users: UserRepository,
    authProperties: AuthProperties,
) : UserAccessRevocationPort {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 끊긴 판정은 접근 토큰 수명보다 조금 길게 둔다 — 그 뒤에는 탈퇴 전에 받은 토큰이 모두 만료다. */
    private val revokedTtl: Duration = authProperties.accessToken.ttl.plus(Duration.ofMinutes(1))

    /**
     * Valkey 읽기가 실패한 뒤 이 시각([System.nanoTime])까지는 묻지 않고 DB 로 간다. 이 판정은 인증 요청마다 지나므로,
     * 안 두면 Valkey 가 멎은 동안 모든 요청이 명령 시한(2초)을 기다리고 요청 수만큼 WARN 이 쌓인다.
     */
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

        /** 장애 조치가 끝나면 곧 다시 캐시를 쓰도록 짧게 둔다. 그동안은 판정마다 DB 를 한 번 읽는다. */
        val BYPASS: Duration = Duration.ofSeconds(10)
    }
}
