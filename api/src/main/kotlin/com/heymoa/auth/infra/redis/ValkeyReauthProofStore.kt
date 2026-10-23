package com.heymoa.auth.infra.redis

import com.heymoa.shared.application.ReauthProofPort
import com.heymoa.shared.domain.ReauthPurpose
import com.heymoa.shared.infra.AuthProperties
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.HexFormat

/**
 * 재로그인 증명(PRO-69, APP-1378). 원문은 32바이트 난수이고 HttpOnly 쿠키로만 나간다. Valkey 에는 원문의 SHA-256 을 키로
 * 「사용자|작업」을 [AuthProperties.ReauthProperties.proofTtl] 동안 둔다. 쓰면 지운다 — 한 번만 쓴다.
 */
@Component
class ValkeyReauthProofStore(private val redis: StringRedisTemplate, private val authProperties: AuthProperties) :
    ReauthProofPort {
    private val random = SecureRandom()

    override fun issue(userId: String, purpose: ReauthPurpose): String {
        val bytes = ByteArray(PROOF_BYTES).also(random::nextBytes)
        val proof = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        redis.opsForValue().set(key(proof), value(userId, purpose), authProperties.reauth.proofTtl)
        return proof
    }

    override fun isValid(proof: String?, userId: String, purpose: ReauthPurpose): Boolean {
        if (proof.isNullOrBlank() || proof.length > MAX_PROOF_LENGTH) return false
        return redis.opsForValue().get(key(proof)) == value(userId, purpose)
    }

    override fun consume(proof: String) {
        redis.delete(key(proof))
    }

    private fun key(proof: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(proof.toByteArray(Charsets.UTF_8))
        return KEY_PREFIX + HexFormat.of().formatHex(digest)
    }

    private fun value(userId: String, purpose: ReauthPurpose) = "$userId|${purpose.name}"

    private companion object {
        const val KEY_PREFIX = "heymoa:auth:reauth:"
        const val PROOF_BYTES = 32
        const val MAX_PROOF_LENGTH = 128
    }
}
