package com.heymoa.common.presentation.api.logging

import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.shared.application.LogContext
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.StackLogCapture
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/**
 * 운영 Loki 는 MDC 를 structured metadata 로 받는다. 메시지에 noteId 를 안 적는 줄(여기선 예외 응답)이 실제 MVC 체인을 지나며
 * 행위자와 경로의 노트를 달고 나오는지 본다(APP-1362). 인터셉터 등록이 빠지면 단위 시험은 초록인 채 운영 줄만 비므로 여기서 잡는다.
 */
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
        // 연결 키는 userId 다. IP 는 Loki 로 나가지 않는다(APP-1365).
        assertThat(mdc).containsEntry(MdcRequestFilter.USER_AGENT, "heymoa-desktop/1.0")
        assertThat(mdc).doesNotContainKey("clientIp")
    }
}
