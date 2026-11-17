package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.StackLogCapture
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class LogContextInterceptorApiTest(private val fixtures: Fixtures) : AbstractApiTest() {
    @Test
    fun `예외 응답 줄에도 행위자 userId 와 경로의 noteId 가 실린다`() {
        val owner = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        val mdc = StackLogCapture(GlobalExceptionHandler::class).use { capture ->
            given().cookie(cookieName(), accessToken(outsider.user)).header("User-Agent", "heymoa-desktop/1.0")
                .get("/v1/notes/${owner.note.id}")
                .then().statusCode(404)
            capture.events.single().mdcPropertyMap
        }

        assertThat(mdc).containsEntry(LogContext.USER_ID, outsider.userId)
        assertThat(mdc).containsEntry(LogContext.NOTE_ID, owner.note.id)
        assertThat(mdc).containsEntry(MdcRequestFilter.USER_AGENT, "heymoa-desktop/1.0")
        assertThat(mdc).doesNotContainKey("clientIp")
    }
}
