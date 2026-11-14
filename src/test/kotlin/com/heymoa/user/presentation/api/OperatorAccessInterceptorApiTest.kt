package com.heymoa.user.presentation.api

import com.heymoa.support.AbstractApiTest
import com.heymoa.support.Operators
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import io.restassured.RestAssured.given
import io.restassured.specification.RequestSpecification
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/**
 * 운영자 전용 경로를 한 곳에서 지키는지 본다(APP-1615). 운영자가 아니면 모든 운영자 경로가 본문·경로 값과 상관없이 이 서버에 없는 경로와 같은
 * 404(상태·본문)이고, 로그인하지 않으면 다른 보호 경로와 같은 401 이다.
 */
class OperatorAccessInterceptorApiTest(private val fixtures: Fixtures, private val operators: Operators) :
    AbstractApiTest() {
    private lateinit var operator: User
    private lateinit var member: User

    @BeforeEach
    fun setUp() {
        operators.clear()
        operator = fixtures.user(email = "operator@example.com")
        member = fixtures.user(email = "member@example.com")
        operators.allow(requireNotNull(operator.id))
    }

    private fun authed(user: User): RequestSpecification =
        given().cookie(cookieName(), accessToken(user)).contentType("application/json")

    private fun call(spec: RequestSpecification, method: String, path: String) = when (method) {
        "GET" -> spec.get(path)
        "PUT" -> spec.put(path)
        else -> spec.post(path)
    }

    @Test
    fun `운영자가 아니면 운영자 경로 전부가 본문이 깨졌어도 없는 경로와 같은 404 다`() {
        val missing = authed(member).get("/v1/no-such-path-for-anyone")
        assertThat(missing.statusCode).isEqualTo(404)
        val missingBody = missing.body.asString()

        OPERATOR_ROUTES.forEach { (method, path) ->
            listOf(null, "{\"broken\":", """{"answer":" ","reason":" ","requestKey":""}""").forEach { body ->
                val response = call(authed(member).let { s -> body?.let(s::body) ?: s }, method, path)
                assertThat(response.statusCode).describedAs("$method $path $body").isEqualTo(404)
                assertThat(response.body.asString()).describedAs("$method $path $body").isEqualTo(missingBody)
            }
        }
    }

    @Test
    fun `로그인하지 않으면 다른 보호 경로와 같은 401 이다`() {
        val protected = given().get("/v1/users/me")
        assertThat(protected.statusCode).isEqualTo(401)

        OPERATOR_ROUTES.forEach { (method, path) ->
            val response = call(given().contentType("application/json"), method, path)
            assertThat(response.statusCode).describedAs("$method $path").isEqualTo(401)
            assertThat(response.body.asString()).isEqualTo(protected.body.asString())
        }
    }

    @Test
    fun `운영자는 통과해 조회를 받고 잘못된 본문에는 검증이 돈다`() {
        listOf("/v1/admin/users", "/v1/admin/feedbacks", "/v1/billing/operator/reviews").forEach { path ->
            assertThat(authed(operator).get(path).statusCode).describedAs(path).isEqualTo(200)
        }
        val invalid = authed(operator).body("""{"answer":" "}""").put("/v1/admin/feedbacks/0HZX2K7M9Q4AJ/answer")
        assertThat(invalid.statusCode).isEqualTo(400)
        // 운영자에게도 없는 경로는 없는 경로다
        assertThat(authed(operator).get("/v1/admin/no-such-thing").statusCode).isEqualTo(404)
    }

    @Test
    fun `목록이 비면 운영자 목록에 있던 사람도 404 다`() {
        operators.clear()

        assertThat(authed(operator).get("/v1/admin/users").statusCode).isEqualTo(404)
    }

    private companion object {
        val OPERATOR_ROUTES = listOf(
            "PUT" to "/v1/admin/feedbacks/0HZX2K7M9Q4AJ/answer",
            "GET" to "/v1/admin/users",
            "GET" to "/v1/admin/feedbacks",
            "GET" to "/v1/admin/no-such-thing",
            "GET" to "/v1/billing/operator/reviews",
            "POST" to "/v1/billing/operator/payments/0HZX2K7M9Q4AJ/refunds",
            "POST" to "/v1/billing/operator/attempts/0HZX2K7M9Q4AJ/resolution",
            "POST" to "/v1/billing/operator/refunds/0HZX2K7M9Q4AJ/resolution",
            "POST" to "/v1/billing/operator/reviews/NOT_A_KIND/0HZX2K7M9Q4AJ/acknowledgement",
        )
    }
}
