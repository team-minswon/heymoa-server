package com.heymoa.billing.infra.crypto

import com.heymoa.billing.application.BillingSecretPort
import com.heymoa.billing.domain.SecretText
import org.springframework.security.crypto.encrypt.AesGcmBytesEncryptor
import org.springframework.security.crypto.encrypt.BytesEncryptor
import org.springframework.stereotype.Component
import kotlin.text.Charsets.UTF_8

/**
 * 빌링키를 AES-256-GCM(랜덤 IV, 무결성 태그)으로 암호화한다. 연동 토큰의 `TokenEncryptor` 와 같은 방식이고 열에는 바이트 그대로
 * 들어간다. 원문·키를 로그에 남기지 않는다.
 */
@Component
class BillingSecretCipher(private val properties: BillingSecretProperties) : BillingSecretPort {
    private val encryptor: BytesEncryptor? = properties.takeIf { it.configured }?.let {
        AesGcmBytesEncryptor.withPassword(it.key, it.salt).build()
    }

    override val keyVersion: String get() = properties.keyVersion

    override fun encrypt(secret: SecretText): ByteArray = configured().encrypt(secret.reveal().toByteArray(UTF_8))

    override fun decrypt(ciphertext: ByteArray): SecretText =
        SecretText(String(configured().decrypt(ciphertext), UTF_8))

    private fun configured() = checkNotNull(encryptor) { "billing.secret 설정이 비어 있습니다" }
}
