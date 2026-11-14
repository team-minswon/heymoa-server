package com.heymoa.support.acceptance

import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.support.billing.EnforcedBillingWorkspaces
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.domain.User
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.restassured.response.ValidatableResponse
import org.springframework.stereotype.Component
import java.util.UUID

/**
 * 결제 첫 구매 인수 단계. `~를 만든다`·`~되게 한다`는 준비(DB·PG 대역), `~한다`는 HTTP 호출이다.
 * 카드 발급은 시험 PG 대역([ScriptedBillingProvider])이 받는다. 시험 프로필에는 시계가 없어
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
    data class 카드_등록(val setupId: String)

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
        return 카드_등록(setupId = data.getString("data.setupId"))
    }

    /** 카드 정보를 제출한다. 서버가 그 자리에서 빌키를 발급받고, 첫 승인은 worker 가 보낸다. */
    fun 카드를_제출한다(관리자: User, 공간: Workspace, 등록: 카드_등록): ValidatableResponse = auth.로그인한(관리자)
        .body(
            mapOf(
                "cardNumber" to "4111111111111111",
                "expiryMonth" to "12",
                "expiryYear" to "30",
                "identity" to "800101",
                "passwordPrefix" to "12",
            ),
        )
        .post("/v1/workspaces/${공간.id}/billing/setups/${등록.setupId}/card")
        .then()
        .statusCode(200)

    fun 결제_worker_가_돈다() {
        runBillingTickService()
    }

    fun 등록_상태를_조회한다(관리자: User, 등록: 카드_등록): ValidatableResponse = auth.로그인한(관리자)
        .get("/v1/me/billing/setups/${등록.setupId}")
        .then()
}
