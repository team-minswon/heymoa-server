package com.heymoa.common.presentation.api

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.Locale

class ApiLocaleResolverTest {
    @Test
    fun `ko 와 en 중 가중치 순으로 먼저 맞는 것을 고르고 없으면 ko 다`() {
        val cases = mapOf(
            null to Locale.KOREAN,
            "" to Locale.KOREAN,
            "ja" to Locale.KOREAN,
            "*" to Locale.KOREAN,
            "not a header;;" to Locale.KOREAN,
            "en" to Locale.ENGLISH,
            "en-US" to Locale.ENGLISH,
            "en-US,ko;q=0.9" to Locale.ENGLISH,
            "ko-KR,en;q=0.8" to Locale.KOREAN,
            "ja,en;q=0.5" to Locale.ENGLISH,
            "ko;q=0.1,en;q=0.9" to Locale.ENGLISH,
        )
        cases.forEach { (header, expected) ->
            assertEquals(expected, ApiLocaleResolver.resolve(header), "header=$header")
        }
    }
}
