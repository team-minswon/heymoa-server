package com.heymoa.integration.infra

import org.springframework.security.crypto.encrypt.Encryptors
import org.springframework.security.crypto.encrypt.TextEncryptor
import org.springframework.stereotype.Component

/**
 * 도구 연동 토큰을 저장 전 암호화한다. AES-256-GCM(랜덤 IV, 무결성 태그) — Spring Security `Encryptors.delux`.
 * key/salt는 [IntegrationProperties.encryption] (env). salt는 hex 문자열이어야 한다.
 */
@Component
class TokenEncryptor(properties: IntegrationProperties) {
    private val delegate: TextEncryptor = Encryptors.delux(
        properties.encryption.key,
        properties.encryption.salt,
    )

    fun encrypt(plainText: String): String = delegate.encrypt(plainText)

    fun decrypt(cipherText: String): String = delegate.decrypt(cipherText)
}
