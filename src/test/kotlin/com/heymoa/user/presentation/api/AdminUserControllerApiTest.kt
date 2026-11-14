package com.heymoa.user.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.Operators
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.log.LogCapture
import com.heymoa.user.application.ListAdminUsersService
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** 운영자 사용자 목록을 진입부터 DB 까지 본다(APP-1615). 항목별 값은 `AdminUserDaoImplIT` 가 본다. */
class AdminUserControllerApiTest(private val fixtures: Fixtures, private val operators: Operators) : AbstractApiTest() {
    private lateinit var operator: User

    @BeforeEach
    fun setUp() {
        operators.clear()
        operator = fixtures.user(name = "운영자", email = "operator@example.com")
        operators.allow(requireNotNull(operator.id))
    }

    private fun list(query: String = "") =
        given().cookie(cookieName(), accessToken(operator)).get("/v1/admin/users$query").then()

    @Test
    fun `가입 최신순으로 한 쪽씩 주고 다음 쪽 커서를 준다`() {
        val newest = fixtures.user(name = "새 사용자", email = "newest@example.com")

        val first = list("?limit=1").statusCode(200)
            .body("data.users.size()", equalTo(1))
            .body("data.users[0].userId", equalTo(newest.id))
            .body("data.users[0].name", equalTo("새 사용자"))
            .body("data.users[0].email", equalTo("newest@example.com"))
            .body("data.users[0].meetingCount", equalTo(0))
            .body("data.users[0].teamRecorded", equalTo(false))
            .body("data.hasMore", equalTo(true))
            .body("data.nextUserId", equalTo(newest.id))
            .extract()
        val nextCreatedAt = first.path<String>("data.nextCreatedAt")

        list("?limit=1&afterCreatedAt=$nextCreatedAt&afterUserId=${newest.id}").statusCode(200)
            .body("data.users[0].userId", equalTo(operator.id))
            .body("data.hasMore", equalTo(false))
            .body("data.nextCreatedAt", nullValue())
            .body("data.nextUserId", nullValue())
    }

    @Test
    fun `쪽 크기는 1 에서 500 까지다`() {
        list("?limit=0").statusCode(400)
        list("?limit=501").statusCode(400)
        list("?limit=500").statusCode(200)
    }

    @Test
    fun `감사 로그는 운영자 id 와 건수만 싣고 이름·이메일은 싣지 않는다`() {
        fixtures.user(name = "고객 이름", email = "customer@example.com")

        LogCapture(ListAdminUsersService::class).use { logs ->
            list().statusCode(200)

            assertThat(logs.lines("운영자 조회 완료"))
                .containsExactly("운영자 조회 완료: userId=${operator.id}, target=users, count=2")
            assertThat(logs.messages().joinToString("\n"))
                .doesNotContain("customer@example.com", "고객 이름", "operator@example.com", "운영자,")
        }
    }
}
