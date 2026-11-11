package com.heymoa.support.acceptance

import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.RestAssured.given
import io.restassured.config.RedirectConfig.redirectConfig
import io.restassured.config.RestAssuredConfig
import io.restassured.path.json.JsonPath
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * 결제 첫 구매 인수 단계. `~를 만든다`·`~되게 한다`는 준비(DB·PG 대역), `~한다`는 HTTP 호출이다.
 * PG 화면은 시험 PG 대역([ScriptedBillingProvider])이 준 등록 파라미터로 callback 을 직접 불러 흉내 낸다. 시험 프로필에는 시계가 없어
 * worker 는 [결제_worker_가_돈다] 가 tick 을 직접 부른다(운영 배선은 로컬 스모크로 확인, `docs/issues/PRO-75-billing/local-run.md`).
 */
@Component
class BillingSteps(
    private val auth: AcceptanceAuth,
    private val fixtures: Fixtures,
    private val enforced: EnforcedBillingWorkspaces,
    private val pg: ScriptedBillingProvider,
    private val runBillingTickService: RunBillingTickService,
) {
    /** 새로 연 등록에서 브라우저가 들고 PG 로 가는 값. */
    data class 카드_등록(val setupId: String, val state: String, val customerKey: String)

    private val noRedirect = RestAssuredConfig.config().redirect(redirectConfig().followRedirects(false))

    // ── 준비 ──────────────────────────────────────────────

    fun 결제_집행_공간을_만든다(): Workspace = fixtures.workspace("결제팀").also { enforced.enforce(requireNotNull(it.id)) }

    fun 구성원을_만든다(공간: Workspace, 역할: WorkspaceMemberRole): User = fixtures.user().also { fixtures.member(공간, it, 역할) }

    fun 다음_승인이_거절되게_한다() = pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)

    // ── 실행 ──────────────────────────────────────────────

    fun 요금제를_조회한다(사용자: User, 공간: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${공간.id}/billing")
        .then()

    fun 녹음_사용량을_조회한다(사용자: User, 공간: Workspace): ValidatableResponse = auth.로그인한(사용자)
        .get("/v1/workspaces/${공간.id}/billing/usage")
        .then()

    fun 주문서를_만든다(관리자: User, 공간: Workspace): 카드_등록 {
        val data = auth.로그인한(관리자)
            .body(
                mapOf(
                    "purpose" to "PURCHASE",
                    "expectedProductVersion" to "TEST_MONTHLY_V1",
                    "agreementVersion" to "BILLING_TEST_V1",
                    "requestKey" to UUID.randomUUID().toString(),
                ),
            )
            .post("/v1/workspaces/${공간.id}/billing/setups")
            .then()
            .statusCode(201)
            .extract()
            .jsonPath()
        return 카드_등록(
            setupId = data.getString("data.setupId"),
            state = data.getString("data.registration.redirectUrl").substringAfter("state="),
            customerKey = data.getString("data.registration.parameters.customerKey"),
        )
    }

    /** PG 인증 화면에서 카드를 고른 브라우저가 서버 callback 으로 돌아온다. 로그인 쿠키 없이 온다. */
    fun 카드_인증을_마친다(등록: 카드_등록): ValidatableResponse = given().config(noRedirect)
        .queryParam("setupId", 등록.setupId)
        .queryParam("state", 등록.state)
        .queryParam("authKey", "fake-auth-approve-" + UUID.randomUUID())
        .queryParam("customerKey", 등록.customerKey)
        .get("/v1/billing/returns/success")
        .then()
        .statusCode(303)

    fun 등록을_완료한다(관리자: User, 공간: Workspace, 등록: 카드_등록): ValidatableResponse = auth.로그인한(관리자)
        .post("/v1/workspaces/${공간.id}/billing/setups/${등록.setupId}/complete")
        .then()
        .statusCode(202)

    fun 결제_worker_가_돈다() {
        runBillingTickService()
    }

    fun 등록_상태를_조회한다(관리자: User, 등록: 카드_등록): ValidatableResponse = auth.로그인한(관리자)
        .get("/v1/me/billing/setups/${등록.setupId}")
        .then()

    /** 요금제 조회가 준 청구 상세(실패 시도·버전)를 그대로 실어 다시 결제한다. */
    fun 다시_결제한다(관리자: User, 공간: Workspace, 청구_상세: JsonPath): ValidatableResponse = auth.로그인한(관리자)
        .body(
            mapOf(
                "requestKey" to UUID.randomUUID().toString(),
                "expectedFailedAttemptId" to 청구_상세.getString("data.detail.latestAttempt.attemptId"),
                "expectedVersion" to 청구_상세.getLong("data.detail.subscriptionVersion"),
                "methodVersion" to 청구_상세.getLong("data.detail.methodVersion"),
            ),
        )
        .post("/v1/workspaces/${공간.id}/billing/cycles/${청구_상세.getString("data.detail.openCycleId")}/attempts")
        .then()
        .statusCode(202)
}
