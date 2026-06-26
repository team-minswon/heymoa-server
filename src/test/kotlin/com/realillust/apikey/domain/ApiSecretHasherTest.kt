package com.realillust.apikey.domain

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ApiSecretHasherTest {

    @Test
    fun `API secret은 sk live prefix와 4자리 suffix를 가진다`() {
        val generator = ApiSecretGenerator()

        val secret = generator.generate()

        assertThat(secret.value).startsWith("sk_live_")
        assertThat(secret.suffix).hasSize(4)
        assertThat(secret.value.takeLast(4)).isEqualTo(secret.suffix)
    }

    @Test
    fun `같은 secret과 pepper는 같은 hash를 만든다`() {
        val hasher = ApiSecretHasher("test-pepper")

        val first = hasher.hash("sk_live_test_secret")
        val second = hasher.hash("sk_live_test_secret")

        assertThat(first).isEqualTo(second)
        assertThat(first).isNotEqualTo("sk_live_test_secret")
    }

    @Test
    fun `다른 pepper는 다른 hash를 만든다`() {
        val first = ApiSecretHasher("first-pepper").hash("sk_live_test_secret")
        val second = ApiSecretHasher("second-pepper").hash("sk_live_test_secret")

        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `key id는 key prefix를 가진다`() {
        val generator = ApiKeyIdGenerator()

        val keyId = generator.generate()

        assertThat(keyId).startsWith("key_")
        assertThat(keyId.length).isGreaterThan(12)
    }
}
