package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.PaymentMethodRepository
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.DeleteWorkspaceService
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** 구독 관리 API 의 접근 규칙(APP-1559). 비멤버 404·비ADMIN 403, 내 결제 내역은 내가 결제한 것만(지운 공간 포함). */
class BillingSubscriptionControllerApiTest(
    private val scenario: BillingScenario,
    private val runBillingTickService: RunBillingTickService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val users: UserRepository,
    private val pg: ScriptedBillingProvider,
) : AbstractApiTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @Test
    fun `공간 결제 상세는 비멤버에게 404, 멤버에게 403, ADMIN 에게 200 이다`() {
        val team = scenario.team()
        val paymentId = purchased(team)
        val outsider = scenario.team()

        authed(outsider.adminId).get(payment(team, paymentId)).then().statusCode(404)
        authed(team.memberId).get(payment(team, paymentId)).then().statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        authed(team.adminId).get(payment(team, paymentId)).then().statusCode(200)
            .body("data.paymentId", equalTo(paymentId))
            .body("data.payerIsMe", equalTo(true))
        // 다른 공간의 결제 id 로는 찾을 수 없다
        val other = purchased(outsider)
        authed(team.adminId).get(payment(team, other)).then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_NOT_FOUND"))
    }

    @Test
    fun `내 결제 내역은 내가 결제한 것만이고 지운 공간의 결제도 남는다`() {
        val team = scenario.team(admins = 2)
        val paymentId = purchased(team)

        authed(team.adminIds[1]).get(MY_PAYMENTS).then().statusCode(200).body("data.payments", hasSize<Any>(0))
        deleteWorkspaceService(team.adminId, team.workspaceId, team.name)

        authed(team.adminId).get(MY_PAYMENTS).then().statusCode(200)
            .body("data.payments", hasSize<Any>(1))
            .body("data.payments[0].paymentId", equalTo(paymentId))
            .body("data.payments[0].workspaceName", equalTo(team.name))
    }

    @Test
    fun `해지 예약은 ADMIN 만 하고 멤버는 403 이다`() {
        val team = scenario.team()
        purchased(team)
        val version = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).version
        val body = mapOf("requestKey" to "cancel-1", "expectedVersion" to version)

        authed(team.memberId).body(body).post(cancel(team)).then().statusCode(403)
        authed(team.adminId).body(body).post(cancel(team)).then().statusCode(200)
            .body("data.cancelAtPeriodEnd", equalTo(true))
    }

    @Test
    fun `카드 삭제는 멤버에게 403 이고 다른 공간의 카드 id 는 409 이며 그 카드는 그대로다`() {
        val team = scenario.team()
        purchased(team)
        val outsider = scenario.team()
        purchased(outsider)
        val mine = activeMethodId(team)
        val theirs = activeMethodId(outsider)

        authed(team.memberId).delete(method(team, mine)).then().statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        // 살아 있는 구독의 카드라 이 공간의 root 로 보면 IN_USE 이다 — 코드가 STATE_CHANGED 인 것은 root 일치에서 막혔기 때문이다
        authed(team.adminId).delete(method(team, theirs)).then().statusCode(409)
            .body("error.code", equalTo("BILLING_STATE_CHANGED"))
        listOf(mine, theirs).forEach {
            assertThat(requireNotNull(methods.findById(it)).keyDeletionRequestedAt).isNull()
        }
    }

    private fun activeMethodId(team: BillingScenario.Team): String {
        val root = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        return requireNotNull(requireNotNull(methods.findActiveBySubscriptionId(requireNotNull(root.id))).id)
    }

    private fun method(team: BillingScenario.Team, methodId: String) =
        "/v1/workspaces/${team.workspaceId}/billing/payment-methods/$methodId"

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

    private fun payment(team: BillingScenario.Team, paymentId: String) =
        "/v1/workspaces/${team.workspaceId}/billing/payments/$paymentId"

    private fun cancel(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/subscription/cancel"

    private companion object {
        const val MY_PAYMENTS = "/v1/me/billing/payments"
    }
}
