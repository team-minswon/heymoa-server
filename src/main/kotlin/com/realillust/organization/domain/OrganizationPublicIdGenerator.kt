package com.realillust.organization.domain

import org.springframework.stereotype.Component
import java.security.SecureRandom

@Component
class OrganizationPublicIdGenerator {
    private val random = SecureRandom()
    private val alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    fun generate(): String {
        val suffix = CharArray(10) {
            alphabet[random.nextInt(alphabet.length)]
        }.concatToString()

        return "org_$suffix"
    }
}
