package com.heymoa.billing.infra.crypto

import com.heymoa.billing.application.BillingSecretPort
import com.heymoa.billing.domain.SecretText
import org.springframework.security.crypto.encrypt.AesGcmBytesEncryptor
import org.springframework.security.crypto.encrypt.BytesEncryptor
import org.springframework.stereotype.Component
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.text.Charsets.UTF_8

/**
 * 빌링키·authKey 를 AES-256-GCM(랜덤 IV, 무결성 태그)으로 암호화하고 HMAC-SHA256 지문을 만든다. 연동 토큰의 `TokenEncryptor` 와 같은
 * 방식이고 열에는 바이트 그대로 들어간다. 원문·키를 로그에 남기지 않는다.
 */
@Component
class BillingSecretCipher(private val properties: BillingSecretProperties) : BillingSecretPort {
    private val keys: Pair<BytesEncryptor, SecretKeySpec>? = properties.takeIf { it.configured }?.let {
        AesGcmBytesEncryptor.withPassword(it.key, it.salt).build() to
            SecretKeySpec(it.fingerprintKey.toByteArray(UTF_8), HMAC)
    }

    override val keyVersion: String get() = properties.keyVersion

    override val configured: Boolean get() = keys != null

    override fun encrypt(secret: SecretText): ByteArray = configured().first.encrypt(secret.reveal().toByteArray(UTF_8))

    override fun decrypt(ciphertext: ByteArray): SecretText =
        SecretText(String(configured().first.decrypt(ciphertext), UTF_8))

    override fun digest(value: String): ByteArray =
        Mac.getInstance(HMAC).apply { init(configured().second) }.doFinal(value.toByteArray(UTF_8))

    private fun configured() = checkNotNull(keys) { "billing.secret 설정이 비어 있습니다" }

    companion object {
        private const val HMAC = "HmacSHA256"
    }
}
