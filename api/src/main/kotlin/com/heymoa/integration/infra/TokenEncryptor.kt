package com.heymoa.integration.infra

import com.heymoa.integration.application.TokenEncryptionPort
import com.heymoa.shared.infra.IntegrationProperties
import org.springframework.security.crypto.codec.Hex
import org.springframework.security.crypto.encrypt.AesGcmBytesEncryptor
import org.springframework.security.crypto.encrypt.BytesEncryptor
import org.springframework.stereotype.Component
import kotlin.text.Charsets.UTF_8

/**
 * AES-256-GCM 입니다. 옛 `Encryptors.delux` 암호문과 키 유도가 달라 호환되지 않고, 남은 행은 GCM 태그가 어긋나 예외가 납니다.
 * `Encryptors` 는 Security 7 에서 deprecated 되고 `HexEncodingTextEncryptor` 는 package-private 이라 hex 인코딩을 여기서 합니다.
 */
@Component
class TokenEncryptor(properties: IntegrationProperties) : TokenEncryptionPort {
    private val delegate: BytesEncryptor = AesGcmBytesEncryptor
        .withPassword(properties.encryption.key, properties.encryption.salt)
        .build()

    override fun encrypt(plainText: String): String = String(Hex.encode(delegate.encrypt(plainText.toByteArray(UTF_8))))

    override fun decrypt(cipherText: String): String = String(delegate.decrypt(Hex.decode(cipherText)), UTF_8)
}
