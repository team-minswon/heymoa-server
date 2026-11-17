package com.heymoa.integration.application

interface TokenEncryptionPort {
    fun encrypt(plainText: String): String

    fun decrypt(cipherText: String): String
}
