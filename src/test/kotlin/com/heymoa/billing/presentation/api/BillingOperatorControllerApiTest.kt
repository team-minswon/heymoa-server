package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingOperators
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.support.fixture.Fixtures
import com.heymoa.user.application.UserRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItems
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** 운영자 환불 입구. 운영자 목록 밖은 그 공간의 ADMIN 이어도 404, 운영자는 공간 멤버가 아니어도 202 다. */
class BillingOperatorControllerApiTest(
    private val scenario: BillingScenario,
    private val runBillingTickService: RunBillingTickService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val users: UserRepository,
    private val fixtures: Fixtures,
    private val operators: BillingOperators,
    private val pg: ScriptedBillingProvider,
) : AbstractApiTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `운영자 목록 밖은 404 이고 운영자는 공간 멤버가 아니어도 환불 의도를 남긴다`() {
        val team = scenario.team()
        val paymentId = purchased(team)
        val operatorId = requireNotNull(fixtures.user().id)
        val body = mapOf("reason" to "문의로 환불", "requestKey" to "refund-1")

        authed(team.adminId).body(body).post(refund(paymentId)).then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_NOT_FOUND"))
        authed(operatorId).body(body).post(refund(paymentId)).then().statusCode(404)

        operators.allow(operatorId)
        authed(operatorId).body(mapOf("reason" to " ", "requestKey" to "refund-1")).post(refund(paymentId))
            .then().statusCode(400)
        authed(operatorId).body(body).post(refund(paymentId)).then().statusCode(202)
            .body("data.paymentId", equalTo(paymentId))
            .body("data.origin", equalTo("OPERATOR"))
            .body("data.status", equalTo("PENDING"))
    }

    @Test
    fun `운영자가 아니면 본문이 잘못됐거나 없거나 깨져도 검증보다 먼저 404 다`() {
        val team = scenario.team()
        val paymentId = purchased(team)
        val operatorId = requireNotNull(fixtures.user().id)
        val invalid = mapOf("reason" to " ", "requestKey" to "")

        // 운영자 목록이 빈 기본값일 때(다른 시험이 더한 운영자를 비운다)
        operators.ids.clear()
        authed(team.adminId).body(invalid).post(refund(paymentId)).then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_NOT_FOUND"))
        authed(team.adminId).post(refund(paymentId)).then().statusCode(404)
        authed(team.adminId).body("{\"reason\":").post(refund(paymentId)).then().statusCode(404)

        // 목록에 다른 사람만 있을 때
        operators.allow(operatorId)
        authed(team.adminId).body(invalid).post(refund(paymentId)).then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_NOT_FOUND"))
        authed(team.adminId).post(refund(paymentId)).then().statusCode(404)
        authed(team.adminId).body("{\"reason\":").post(refund(paymentId)).then().statusCode(404)

        authed(operatorId).body(invalid).post(refund(paymentId)).then().statusCode(400)
            .body("error.details.field", hasItems("reason", "requestKey"))
        authed(operatorId).body("{\"reason\":").post(refund(paymentId)).then().statusCode(400)
    }

    @Test
    fun `운영자가 아니면 목록·확정·확인함도 본문과 경로 값이 깨져도 404 이고 운영자에게만 검증이 돈다`() {
        val team = scenario.team()
        val paymentId = purchased(team)
        val operatorId = requireNotNull(fixtures.user().id)
        val paths = listOf(
            "/v1/billing/operator/attempts/$paymentId/resolution",
            "/v1/billing/operator/refunds/$paymentId/resolution",
            "/v1/billing/operator/reviews/SETUP/$paymentId/acknowledgement",
            "/v1/billing/operator/reviews/NOT_A_KIND/$paymentId/acknowledgement",
        )
        operators.ids.clear()

        authed(team.adminId).get("/v1/billing/operator/reviews").then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_NOT_FOUND"))
        paths.forEach { path ->
            authed(team.adminId).body("{\"outcome\":").post(path).then().statusCode(404)
            authed(team.adminId).post(path).then().statusCode(404)
        }

        operators.allow(operatorId)
        authed(operatorId).get("/v1/billing/operator/reviews").then().statusCode(200)
            .body("data.reviews.size()", equalTo(0))
        // 승인 확정에는 PG 결제 키가 있어야 한다
        authed(operatorId).body(mapOf("outcome" to "APPROVED", "reason" to "확인", "requestKey" to "r-1"))
            .post(paths[0]).then().statusCode(400)
        // 수동 확인이 없는 승인은 대상이 아니다
        authed(operatorId).body(
            mapOf(
                "outcome" to "APPROVED",
                "pgTransactionKey" to "pay",
                "reason" to "확인",
                "requestKey" to "r-1",
            ),
        )
            .post(paths[0]).then().statusCode(409)
            .body("error.code", equalTo("BILLING_STATE_CHANGED"))
    }

    private fun purchased(team: BillingScenario.Team): String {
        scenario.completed(team)
        runBillingTickService()
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        return requireNotNull(attempts.findAllByCycleId(requireNotNull(root.currentPaidCycleId)).single().id)
    }

    private fun authed(userId: String) = given().cookie(
        cookieName(),
        accessToken(requireNotNull(users.findById(userId))),
    ).contentType("application/json")

    private fun refund(paymentId: String) = "/v1/billing/operator/payments/$paymentId/refunds"
}
