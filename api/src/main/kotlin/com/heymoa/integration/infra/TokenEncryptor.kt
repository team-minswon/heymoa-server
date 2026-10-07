package com.heymoa.integration.infra

import com.heymoa.integration.application.TokenEncryptionPort
import com.heymoa.shared.infra.IntegrationProperties
import org.springframework.security.crypto.codec.Hex
import org.springframework.security.crypto.encrypt.AesGcmBytesEncryptor
import org.springframework.security.crypto.encrypt.BytesEncryptor
import org.springframework.stereotype.Component
import kotlin.text.Charsets.UTF_8

/**
 * 도구 연동 토큰을 저장 전 암호화한다. AES-256-GCM(랜덤 IV, 무결성 태그).
 * key/salt는 [IntegrationProperties.encryption] (env). salt는 hex 문자열이어야 한다.
 *
 * 🔴 **`Encryptors.delux` 에서 옮겨 왔고 옛 암호문과 호환되지 않는다.** 키 유도가 다르다 --
 * PBKDF2-HMAC-SHA1 1,024회에서 **SHA256 600,000회**로 갔다. 그래서 이 변경은
 * **운영 `tool_connections` 를 비우고 배포**해야 하며, 사용자는 Linear·GitHub 을 재연동한다.
 * 남은 행이 있어도 조용히 오염되지 않고 예외가 난다 -- GCM 인증 태그가 어긋나기 때문이고,
 * [TokenEncryptorTest] 가 그 성질을 지킨다.
 *
 * `Encryptors` 의 팩토리들은 Security 7 에서 전부 deprecated 됐다. hex 인코딩은 그쪽이
 * `HexEncodingTextEncryptor` 로 해 주던 것인데 그 클래스가 package-private 이라 여기서 한다 --
 * **칼럼에 들어가는 모양(hex 문자열)은 옛것과 같다.**
 */
@Component
class TokenEncryptor(properties: IntegrationProperties) : TokenEncryptionPort {
    private val delegate: BytesEncryptor = AesGcmBytesEncryptor
        .withPassword(properties.encryption.key, properties.encryption.salt)
        .build()

    override fun encrypt(plainText: String): String = String(Hex.encode(delegate.encrypt(plainText.toByteArray(UTF_8))))

    override fun decrypt(cipherText: String): String = String(delegate.decrypt(Hex.decode(cipherText)), UTF_8)
}
