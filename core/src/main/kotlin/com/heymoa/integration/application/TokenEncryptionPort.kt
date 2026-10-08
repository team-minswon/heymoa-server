package com.heymoa.integration.application

/** 도구 연동 토큰을 저장 전에 암호화하고 읽을 때 푼다. 구현은 infra 의 `TokenEncryptor` 다. */
interface TokenEncryptionPort {
    fun encrypt(plainText: String): String

    fun decrypt(cipherText: String): String
}
