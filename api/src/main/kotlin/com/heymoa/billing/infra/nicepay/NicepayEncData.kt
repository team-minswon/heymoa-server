package com.heymoa.billing.infra.nicepay

import com.heymoa.billing.domain.CardCredentials
import java.nio.charset.StandardCharsets
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 빌키 발급 `encData`(`encMode=A2`)입니다. AES256/CBC/PKCS5Padding, 키는 SecretKey 32바이트, IV 는 SecretKey 앞 16바이트, 결과는 hex 입니다.
 */
object NicepayEncData {
    const val MODE = "A2"

    fun encrypt(card: CardCredentials, secretKey: String): String {
        val key = secretKey.toByteArray(StandardCharsets.UTF_8)
        require(key.size == KEY_BYTES) { "billing.nicepay.secret-key 는 32바이트여야 합니다" }
        val plain = "cardNo=${card.number}&expYear=${card.expiryYear}&expMonth=${card.expiryMonth}" +
            "&idNo=${card.identity}&cardPw=${card.passwordPrefix}"
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(key.copyOf(IV_BYTES)))
        return cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    const val TRANSFORMATION = "AES/CBC/PKCS5Padding"
    const val KEY_BYTES = 32
    const val IV_BYTES = 16
}
