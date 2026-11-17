package com.heymoa.support.acceptance

import com.heymoa.support.mockserver.MockServers
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import okhttp3.mockwebserver.MockResponse
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

@Component
class IntegrationSteps(private val auth: AcceptanceAuth) {
    fun provider가_토큰을_내준다() {
        MockServers.oauth.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"access_token":"plain-at","refresh_token":"plain-rt","expires_in":3600,"scope":"read"}"""),
        )
    }

    /** 리다이렉트를 따라가지 않습니다. 따라가면 실제 Linear 로 나갑니다. */
    fun 연동을_시작한다(사용자: User, 워크스페이스: Workspace, provider: String): 연동시작 {
        val 응답 = auth.로그인한(사용자)
            .redirects().follow(false)
            .get("/v1/workspaces/${워크스페이스.id}/integrations/$provider/authorize")
            .then()
            .statusCode(302)
            .extract()
        val state = UriComponentsBuilder.fromUriString(응답.header("Location"))
            .build()
            .queryParams
            .getFirst("state")
        return 연동시작(
            state = requireNotNull(state) { "authorize가 state를 안 실었습니다." },
            nonce = 응답.cookie(nonce쿠키이름(provider)),
            authorizeUrl = 응답.header("Location"),
        )
    }

    fun provider가_콜백으로_돌려보낸다(
        provider: String,
        state: String,
        nonce: String?,
        code: String = "auth-code",
    ): ValidatableResponse = given()
        .redirects().follow(false)
        .let { if (nonce == null) it else it.cookie(nonce쿠키이름(provider), nonce) }
        .get("/v1/integrations/$provider/callback?code=$code&state=$state")
        .then()

    fun 연동을_해제한다(사용자: User, 워크스페이스: Workspace, provider: String): ValidatableResponse = auth.로그인한(사용자)
        .delete("/v1/workspaces/${워크스페이스.id}/integrations/$provider")
        .then()

    fun 연동_목록을_조회한다(사용자: User, 워크스페이스: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${워크스페이스.id}/integrations")
        .then()

    private fun nonce쿠키이름(provider: String): String = "integration_oauth_nonce_${provider.uppercase()}"
}

data class 연동시작(val state: String, val nonce: String?, val authorizeUrl: String)
