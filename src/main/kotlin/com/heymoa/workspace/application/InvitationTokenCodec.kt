package com.heymoa.workspace.application

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

data class InvitationToken(val token: String, val digest: String)

/**
 * 초대 이메일 링크에 싣는 토큰을 발급·해싱한다. 토큰 원본은 링크에만 존재하고
 * DB·로그에는 SHA-256 digest만 남긴다 — DB가 유출돼도 링크를 재구성할 수 없다.
 */
@Component
class InvitationTokenCodec {
    private val random = SecureRandom()

    fun issue(): InvitationToken {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        return InvitationToken(token = token, digest = digest(token))
    }

    fun digest(token: String): String = MessageDigest.getInstance("SHA-256")
        .digest(token.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    companion object {
        private const val TOKEN_BYTES = 32
    }
}
