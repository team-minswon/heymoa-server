package com.heymoa.common.presentation.api.response

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale
import java.util.Properties

class AppErrorTypeTest {
    @Test
    fun `모든 오류 코드에 한글이 섞이지 않은 영어 문구가 있다`() {
        AppErrorType.entries.forEach {
            assertTrue(it.messageEn.isNotBlank() && HANGUL !in it.messageEn, "$it: ${it.messageEn}")
            assertTrue(it.messageFor(Locale.ENGLISH) == it.messageEn && it.messageFor(Locale.KOREAN) == it.message)
        }
    }

    @Test
    fun `검증 문구의 한국어와 영어 번들은 키가 같다`() {
        fun keys(name: String) = Properties().apply {
            AppErrorTypeTest::class.java.classLoader.getResourceAsStream(name)!!.reader(Charsets.UTF_8).use(::load)
        }.stringPropertyNames()
        val ko = keys("ValidationMessages.properties")
        assertTrue(ko == keys("ValidationMessages_en.properties"), "ko=$ko")
        assertTrue(keys("ValidationMessages_ko.properties").isEmpty())
    }

    private companion object {
        val HANGUL = Regex("[가-힣]")
    }
}
