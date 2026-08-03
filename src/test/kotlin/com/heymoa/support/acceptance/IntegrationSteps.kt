package com.heymoa.support.acceptance

import com.heymoa.support.mockserver.MockServers
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import io.restassured.RestAssured.given
import io.restassured.response.ValidatableResponse
import okhttp3.mockwebserver.MockResponse
import org.springframework.stereotype.Component
import org.springframework.web.util.UriComponentsBuilder

/**
 * 도구 연동(OAuth)에 관한 인수 테스트 단계.
 *
 * authorize가 발급한 **state(URL)와 nonce(쿠키)가 콜백에서 다시 만나는가**가 이 흐름의 전부다.
 * 둘은 서로 다른 HTTP 응답으로 나가고 다른 HTTP 요청으로 돌아오므로, 어느 한쪽만 보는 테스트로는
 * 짝이 맞는지 알 수 없다.
 */
@Component
class IntegrationSteps(private val auth: AcceptanceAuth) {
    // ── 준비 ──────────────────────────────────────────────

    /** provider의 token endpoint가 토큰을 내주게 만든다. */
    fun provider가_토큰을_내준다() {
        MockServers.oauth.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"access_token":"plain-at","refresh_token":"plain-rt","expires_in":3600,"scope":"read"}"""),
        )
    }

    // ── 실행 ──────────────────────────────────────────────

    /**
     * 연동을 시작하고 provider로 보낼 [연동시작] 정보를 돌려준다.
     *
     * 리다이렉트를 따라가지 않는다 — 따라가면 실제 Linear로 나간다. 브라우저가 하듯 응답에서
     * `Location`과 `Set-Cookie`만 꺼낸다.
     */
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

    /** provider가 사용자를 콜백으로 돌려보낸다. [nonce]가 `null`이면 쿠키를 아예 안 싣는다. */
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

    // ── 확인 ──────────────────────────────────────────────

    fun 연동_목록을_조회한다(사용자: User, 워크스페이스: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${워크스페이스.id}/integrations")
        .then()

    /** authorize가 심고 콜백이 읽는 쿠키. 두 엔드포인트가 같은 이름을 봐야 한다는 것이 이 흐름의 전제다. */
    private fun nonce쿠키이름(provider: String): String = "integration_oauth_nonce_${provider.uppercase()}"
}

/** authorize가 브라우저에 건넨 것들. state는 URL로, nonce는 쿠키로 따로 나간다. */
data class 연동시작(val state: String, val nonce: String?, val authorizeUrl: String)
