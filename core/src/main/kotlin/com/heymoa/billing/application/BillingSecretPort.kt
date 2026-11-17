package com.heymoa.billing.application

import com.heymoa.billing.domain.SecretText

interface BillingSecretPort {
    fun encrypt(secret: SecretText): ByteArray

    fun decrypt(ciphertext: ByteArray): SecretText
}
