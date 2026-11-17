package com.heymoa.notification.infra

import com.heymoa.notification.application.UnsubscribeTokenPort
import com.heymoa.notification.application.dto.UnsubscribeToken
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException.Reason
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.shared.infra.MailUnsubscribeProperties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.time.Clock
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * 수신거부 링크 토큰 `{키 번호}.{payload}.{서명}` 입니다. payload 는 `unsubscribe:{종류}:{사용자 id}:{발급 epoch 초}:{무효화 번호}`
 * 의 base64url 이고, 서명은 `{키 번호}.{payload}` 의 HMAC-SHA256 입니다.
 */
@Component
class UnsubscribeTokenCodec(private val properties: MailUnsubscribeProperties, private val clock: Clock) :
    UnsubscribeTokenPort {
    private val secretKey = properties.key.takeIf {
        it.isNotBlank()
    }?.let { SecretKeySpec(it.toByteArray(UTF_8), HMAC) }
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    override fun issue(userId: String, kind: NotificationKind, version: Int): String {
        val key = checkNotNull(secretKey) { "수신거부 서명 키가 없습니다(email.unsubscribe.key)." }
        val payload = encoder.encodeToString(
            listOf(
                PURPOSE,
                kind.name,
                userId,
                clock.instant().epochSecond,
                version,
            ).joinToString(":").toByteArray(UTF_8),
        )
        val signed = "${properties.keyId}.$payload"
        return "$signed.${sign(key, signed)}"
    }

    override fun read(token: String): UnsubscribeToken {
        val parts = token.split(".")
        if (parts.size != 3) throw InvalidUnsubscribeTokenException(Reason.MALFORMED)
        val (keyId, payload, signature) = parts
        val key = secretKey?.takeIf { keyId == properties.keyId.toString() }
            ?: throw InvalidUnsubscribeTokenException(Reason.UNKNOWN_KEY)
        val expected = sign(key, "$keyId.$payload").toByteArray(UTF_8)
        if (!MessageDigest.isEqual(expected, signature.toByteArray(UTF_8))) {
            throw InvalidUnsubscribeTokenException(Reason.BAD_SIGNATURE)
        }
        val fields = runCatching { String(decoder.decode(payload), UTF_8).split(":") }
            .getOrElse { throw InvalidUnsubscribeTokenException(Reason.MALFORMED) }
        if (fields.size != FIELD_COUNT) throw InvalidUnsubscribeTokenException(Reason.MALFORMED)
        if (fields[0] != PURPOSE) throw InvalidUnsubscribeTokenException(Reason.WRONG_PURPOSE)
        val kind = NotificationKind.entries.firstOrNull { it.name == fields[1] }
            ?.takeIf { !it.policy.required && NotificationChannel.EMAIL in it.policy.channels }
            ?: throw InvalidUnsubscribeTokenException(Reason.UNKNOWN_KIND)
        val version = fields[4].toIntOrNull()
        if (fields[2].isBlank() || fields[3].toLongOrNull() == null || version == null) {
            throw InvalidUnsubscribeTokenException(Reason.MALFORMED)
        }
        return UnsubscribeToken(userId = fields[2], kind = kind, version = version)
    }

    private fun sign(key: SecretKeySpec, data: String): String {
        val mac = Mac.getInstance(HMAC)
        mac.init(key)
        return encoder.encodeToString(mac.doFinal(data.toByteArray(UTF_8)))
    }

    private companion object {
        const val HMAC = "HmacSHA256"
        const val PURPOSE = "unsubscribe"
        const val FIELD_COUNT = 5
    }
}
