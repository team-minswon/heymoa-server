package com.heymoa.auth.application

import com.heymoa.auth.application.exception.DeletedUserException
import com.heymoa.eventstream.presentation.api.EventStreamRegistry
import com.heymoa.eventstream.presentation.api.RecordingEmitter
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.stomp.TranscriptionSocketClient
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration

/**
 * 탈퇴 즉시 접근 차단(PRO-69, APP-1378). 같은 접근 토큰의 REST 가 401 이고, 세션 발급이 거절되고, 열려 있던 SSE·WebSocket 이
 * Valkey 알림으로 닫힌다. 다른 인스턴스는 같은 채널을 구독하는 같은 코드라, 이 인스턴스가 자기 발행을 받아 닫는 것으로 본다.
 */
class UserAccessRevocationIT(
    private val fixtures: Fixtures,
    private val revocation: UserAccessRevocationPort,
    private val sessions: IssueSessionHandler,
    private val registry: EventStreamRegistry,
    private val socketClient: TranscriptionSocketClient,
    private val jdbc: JdbcTemplate,
) : AbstractApiTest() {
    private fun delete(userId: String) = jdbc.update(
        "UPDATE users SET deleted_at = now(), email = 'deleted+' || id || '@deleted.invalid' WHERE id = ?",
        userId,
    )

    @Test
    fun `탈퇴 뒤 같은 접근 토큰의 REST 는 401 이다 - 앞서 활성으로 캐시돼 있어도`() {
        val user = fixtures.user()
        val token = accessToken(user)
        given().cookie(cookieName(), token).get("/v1/users/me").then().statusCode(200)

        delete(requireNotNull(user.id))
        revocation.revoke(requireNotNull(user.id))

        given().cookie(cookieName(), token).get("/v1/users/me").then().statusCode(401)
    }

    @Test
    fun `캐시가 비어 있어도 정본(DB)으로 거절한다`() {
        val user = fixtures.user()
        delete(requireNotNull(user.id))

        given().cookie(cookieName(), accessToken(user)).get("/v1/users/me").then().statusCode(401)
    }

    @Test
    fun `탈퇴한 사용자에게는 세션을 발급하지 않는다`() {
        val user = fixtures.user()
        delete(requireNotNull(user.id))

        assertThatThrownBy { sessions.issue(requireNotNull(user.id), null, null) }
            .isInstanceOf(DeletedUserException::class.java)
    }

    @Test
    fun `알림을 받으면 그 사용자의 SSE 연결만 닫는다`() {
        val target = fixtures.user()
        val other = fixtures.user()
        val targetStream = RecordingEmitter()
        val otherStream = RecordingEmitter()
        registry.open(requireNotNull(target.id), null, targetStream)
        registry.open(requireNotNull(other.id), null, otherStream)
        assertThat(targetStream.nextEvent()?.name).isEqualTo("ready")
        assertThat(otherStream.nextEvent()?.name).isEqualTo("ready")

        revocation.revoke(requireNotNull(target.id))

        assertThat(targetStream.awaitCompleted(Duration.ofSeconds(5))).isTrue()
        assertThat(otherStream.awaitCompleted(Duration.ofMillis(300))).isFalse()
        otherStream.disconnect()
    }

    @Test
    fun `알림을 받으면 그 사용자의 WebSocket 을 닫고 다시 붙지 못한다`() {
        val f = fixtures.memberWithNote()
        val cookie = "${cookieName()}=${accessToken(f.user)}"
        socketClient.subscribeNoteTopic(f.noteId, cookie).use { socket ->
            assertThat(socket.isConnected).isTrue()

            delete(f.userId)
            revocation.revoke(f.userId)

            assertThat(socket.awaitClosed(Duration.ofSeconds(5))).isTrue()
        }
        assertThatThrownBy { socketClient.subscribeNoteTopic(f.noteId, cookie) }.isNotNull()
    }
}
