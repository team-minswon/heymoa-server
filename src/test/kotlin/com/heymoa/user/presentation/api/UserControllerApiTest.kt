package com.heymoa.user.presentation.api

import com.heymoa.auth.application.TokenProvider
import com.heymoa.shared.infra.ConsentProperties
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.UserStore
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.http.ContentType
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class UserControllerApiTest(
    private val fixtures: Fixtures,
    private val userStore: UserStore,
    // 존재하지 않는 사용자 ID로 직접 토큰을 발급하는 테스트가 있어 이것만 남긴다.
    private val tokenProvider: TokenProvider,
    private val jdbcTemplate: JdbcTemplate,
    private val consent: ConsentProperties,
) : AbstractApiTest() {
    @Test
    fun `인증 사용자는 자신의 정보를 조회한다`() {
        // 이미지가 단언 대상이라 값을 준다.
        val user = fixtures.user("홍길동", "me@example.com", "https://cdn.heymoa.com/profiles/member.png")

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data.userId", equalTo(user.id))
            .body("data.name", equalTo("홍길동"))
            .body("data.email", equalTo("me@example.com"))
            .body("data.image", equalTo("https://cdn.heymoa.com/profiles/member.png"))
    }

    @Test
    fun `프로필 이미지가 없으면 null 필드를 반환한다`() {
        val user = fixtures.user("홍길동")

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data", hasKey("image"))
            .body("data.image", nullValue())
    }

    @Test
    fun `언어를 고르지 않은 사용자는 null 언어를 반환한다`() {
        val user = fixtures.user("홍길동")

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data", hasKey("language"))
            .body("data.language", nullValue())
    }

    @Test
    fun `화면 언어를 바꾸면 로그인 세션 사용자에도 실린다`() {
        val user = fixtures.user("홍길동")

        // 같은 값을 두 번 보내도 결과가 같다
        repeat(2) {
            given()
                .cookie(cookieName(), accessToken(user))
                .contentType(ContentType.JSON)
                .body("""{"language":"en"}""")
                .patch("/v1/users/me")
                .then()
                .statusCode(200)
                .body("data.userId", equalTo(user.id))
                .body("data.language", equalTo("en"))
        }

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/auth/session")
            .then()
            .statusCode(200)
            .body("data.state", equalTo("authenticated"))
            .body("data.user.language", equalTo("en"))
    }

    @Test
    fun `지원하지 않는 언어는 저장하지 않고 잘못된 요청이다`() {
        val user = fixtures.user("홍길동")

        given()
            .cookie(cookieName(), accessToken(user))
            .contentType(ContentType.JSON)
            .body("""{"language":"ja"}""")
            .patch("/v1/users/me")
            .then()
            .statusCode(400)
            .body("error.code", equalTo("BAD_REQUEST"))

        assertThat(
            jdbcTemplate.queryForObject("select language from users where id = ?", String::class.java, user.id),
        ).isNull()
    }

    @Test
    fun `토큰의 사용자가 존재하지 않으면 인증 실패로 응답한다`() {
        // 토큰 검증이 「없거나 탈퇴한 사용자」를 거절한다(PRO-69, APP-1378). 예전에는 컨트롤러까지 가서 404 였다
        given()
            .cookie(cookieName(), tokenProvider.issueAccessToken("0HZX2K7M9Q4AC"))
            .get("/v1/users/me")
            .then()
            .statusCode(401)
    }

    @Test
    fun `동의 기록이 없으면 다시 동의해야 한다`() {
        val user = fixtures.user("홍길동")

        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data.consentRequired", equalTo(true))
            .body("data.consents.documentType", equalTo(listOf("PRIVACY", "TERMS")))
            .body("data.consents.agreed", equalTo(listOf(false, false)))
    }

    @Test
    fun `같은 버전 동의를 두 번 보내도 기록은 하나이고 처음 시각이 남는다`() {
        val user = fixtures.user("홍길동")
        val body = """{"consents":[{"documentType":"PRIVACY","version":"${consent.privacyVersion}"},""" +
            """{"documentType":"TERMS","version":"${consent.termsVersion}"}]}"""

        repeat(2) {
            if (it == 1) {
                // 두 번째 요청이 시각을 덮는지 보려고 첫 기록을 과거로 돌린다
                jdbcTemplate.update(
                    "update user_consents set agreed_at = '2026-01-01T00:00:00Z' where user_id = ?",
                    user.id,
                )
            }
            given()
                .cookie(cookieName(), accessToken(user))
                .contentType(ContentType.JSON)
                .body(body)
                .post("/v1/users/me/consents")
                .then()
                .statusCode(204)
        }

        val types = jdbcTemplate.queryForList(
            "select document_type from user_consents where user_id = ? and agreed_at = '2026-01-01T00:00:00Z' " +
                "order by document_type",
            String::class.java,
            user.id,
        )
        assertThat(types).containsExactly("PRIVACY", "TERMS")
        assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from user_consents where user_id = ?",
                Int::class.java,
                user.id,
            ),
        )
            .isEqualTo(2)
        given()
            .cookie(cookieName(), accessToken(user))
            .get("/v1/users/me")
            .then()
            .statusCode(200)
            .body("data.consentRequired", equalTo(false))
    }
}
