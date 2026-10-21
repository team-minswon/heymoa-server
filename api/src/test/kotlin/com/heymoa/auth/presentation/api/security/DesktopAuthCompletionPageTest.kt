package com.heymoa.auth.presentation.api.security

import com.heymoa.shared.domain.Language
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.mock.web.MockHttpServletResponse

class DesktopAuthCompletionPageTest {
    @Test
    fun `앱 콜백을 캐시하지 않는 완료 문서와 수동 재열기 링크로 전달한다`() {
        val response = MockHttpServletResponse()
        assertTrue(DesktopAuthCompletionPage.write(response, "app.heymoa:/auth/callback?state=state&code=one-use"))
        assertEquals(200, response.status)
        assertEquals(null, response.redirectedUrl)
        assertEquals("no-store", response.getHeader("Cache-Control"))
        assertEquals("no-referrer", response.getHeader("Referrer-Policy"))
        assertTrue(response.getHeader("Content-Security-Policy")!!.contains("default-src 'none'"))
        assertTrue(response.contentAsString.contains("브라우저 인증을 마쳤습니다"))
        assertTrue(response.contentAsString.contains("<html lang=\"ko\">"))
        assertTrue(response.contentAsString.contains("state=state&amp;code=one-use"))
        assertTrue(response.contentAsString.contains("history.replaceState"))
        // 앱을 연 뒤 일회용 code 가 든 href 를 DOM 에서 지운다.
        assertTrue(response.contentAsString.contains("link.removeAttribute(\"href\")"))
    }

    @Test
    fun `실패를 로그인 완료로 안내하지 않고 콜백 속성의 HTML을 이스케이프한다`() {
        val response = MockHttpServletResponse()
        val callback = "app.heymoa:/auth/callback?error=authentication_failed&state=\"<script>"
        assertTrue(DesktopAuthCompletionPage.write(response, callback))
        assertTrue(response.contentAsString.contains("로그인을 마치지 못했습니다"))
        assertTrue(response.contentAsString.contains("&quot;&lt;script&gt;"))
        assertFalse(response.contentAsString.contains("브라우저 인증을 마쳤습니다"))
    }

    @Test
    fun `영어로 시작한 로그인은 성공과 실패를 영어로 그린다`() {
        val success = MockHttpServletResponse()
        assertTrue(DesktopAuthCompletionPage.write(success, "app.heymoa:/auth/callback?state=s&code=c", Language.EN))
        assertTrue(success.contentAsString.contains("<html lang=\"en\">"))
        assertTrue(success.contentAsString.contains("You're signed in"))
        assertTrue(success.contentAsString.contains("Open HeyMoa"))
        assertFalse(success.contentAsString.contains("브라우저 인증을 마쳤습니다"))

        val failed = MockHttpServletResponse()
        val callback = "app.heymoa:/auth/callback?state=s&error=authentication_failed"
        assertTrue(DesktopAuthCompletionPage.write(failed, callback, Language.EN))
        assertTrue(failed.contentAsString.contains("We couldn't sign you in"))
        assertFalse(failed.contentAsString.contains("로그인을 마치지 못했습니다"))
    }

    @Test
    fun `외부 연동 시작과 일반 웹 주소를 완료 화면으로 바꾸지 않는다`() {
        val response = MockHttpServletResponse()
        assertFalse(DesktopAuthCompletionPage.write(response, "https://linear.app/oauth/authorize?state=state"))
        assertEquals("", response.contentAsString)
    }
}
