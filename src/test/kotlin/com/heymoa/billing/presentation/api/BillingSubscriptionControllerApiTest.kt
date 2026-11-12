package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.PaymentAttemptRepository
import com.heymoa.billing.application.PaymentMethodRepository
import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.billing.application.invoke
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.user.application.UserRepository
import com.heymoa.workspace.application.DeleteWorkspaceService
import io.restassured.RestAssured.given
import io.restassured.response.Response
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.contains
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasItem
import org.hamcrest.Matchers.hasKey
import org.hamcrest.Matchers.hasSize
import org.hamcrest.Matchers.not
import org.hamcrest.Matchers.nullValue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Duration

/** 구독 관리 API 의 접근 규칙(APP-1559). 비멤버 404·비ADMIN 403, 내 결제 내역은 내가 결제한 것만(지운 공간 포함). */
class BillingSubscriptionControllerApiTest(
    private val scenario: BillingScenario,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val deleteWorkspaceService: DeleteWorkspaceService,
    private val subscriptions: SubscriptionRepository,
    private val attempts: PaymentAttemptRepository,
    private val methods: PaymentMethodRepository,
    private val users: UserRepository,
    private val pg: ScriptedBillingProvider,
    private val jdbcTemplate: JdbcTemplate,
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
    fun `공간 결제 내역은 결제자가 아닌 ADMIN 도 보고 멤버는 403, 비멤버는 404 다`() {
        val team = scenario.team(admins = 2)
        purchased(team)
        val outsider = scenario.team()
        val viewer = team.adminIds[1]

        authed(outsider.adminId).get(payments(team)).then().statusCode(404)
            .body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
        authed(team.memberId).get(payments(team)).then().statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        authed(viewer).get(payments(team)).then().statusCode(200)
            .body("data.payments", hasSize<Any>(1))
            .body("data.payments[0].payerIsMe", equalTo(false))
            .body("data.payments[0].payerName", equalTo(requireNotNull(users.findById(team.adminId)).name))
            .body("data.payments[0]", not(hasKey("maskedCard")))
        // 결제자가 탈퇴하면 이름을 모른다
        jdbcTemplate.update("UPDATE users SET deleted_at = now() WHERE id = ?", team.adminId)
        authed(viewer).get(payments(team)).then().statusCode(200)
            .body("data.payments[0].payerName", nullValue())
    }

    @Test
    fun `공간 결제 내역은 이 공간의 보낸 결제만 최신순으로 준다`() {
        val team = scenario.team()
        val first = purchased(team)
        val outsider = scenario.team()
        val theirs = purchased(outsider)
        val end = requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).currentPeriod).end

        // 갱신을 열면 아직 보내지 않은 PENDING 시도가 생긴다 — 내역에 없다
        runBillingRenewalTickService(end)
        authed(team.adminId).get(payments(team)).then().statusCode(200)
            .body("data.payments.paymentId", contains(first))

        runBillingTickService(end + Duration.ofSeconds(1))
        val renewal = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).currentPaidCycleId
        val renewed = requireNotNull(attempts.findAllByCycleId(requireNotNull(renewal)).single().id)
        authed(team.adminId).get(payments(team)).then().statusCode(200)
            .body("data.payments.paymentId", contains(renewed, first))
            .body("data.payments.paymentId", not(hasItem(theirs)))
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
    fun `카드 삭제는 멤버에게 403 이고 다른 공간의 카드 id 는 404 이며 그 카드는 그대로다`() {
        val team = scenario.team()
        purchased(team)
        val outsider = scenario.team()
        purchased(outsider)
        val mine = activeMethodId(team)
        val theirs = activeMethodId(outsider)

        authed(team.memberId).delete(method(team, mine)).then().statusCode(403)
            .body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        // 살아 있는 구독의 카드라 이 공간의 root 로 보면 IN_USE 이다 — 코드가 NOT_FOUND 인 것은 root 일치에서 막혔기 때문이다
        authed(team.adminId).delete(method(team, theirs)).then().statusCode(404)
            .body("error.code", equalTo("BILLING_PAYMENT_METHOD_NOT_FOUND"))
        listOf(mine, theirs).forEach {
            assertThat(requireNotNull(methods.findById(it)).keyDeletionRequestedAt).isNull()
        }
    }

    /**
     * V04 25번 역할 행렬. 구독 명령(해지·재개·카드 삭제)과 공간 결제 조회(상세·내역)를 역할마다 실제 보안 체인과 DB 로 부른다. 비멤버 404·멤버
     * 403 이고 그 시도는 구독을 바꾸지 않는다. ADMIN 은 결제자가 아니어도 업무 판정까지 간다. 역할은 ADMIN·MEMBER 뿐이다 — 보기 전용 역할은
     * 없고, 임시 참여자(`WorkspaceGuest`)는 로그인 주체가 아니라 공간 안의 이름 행이라 이 API 를 부를 수 없다.
     */
    @Test
    fun `구독 명령과 공간 결제 조회는 비멤버 404, 멤버 403 이고 결제자가 아닌 ADMIN 도 업무 판정까지 간다`() {
        val team = scenario.team(admins = 2)
        val paymentId = purchased(team)
        val outsider = scenario.team().adminId
        val methodId = activeMethodId(team)
        val before = version(team)
        val calls: List<(String) -> Response> = listOf(
            { u -> authed(u).body(change("cancel-$u", before)).post(cancel(team)) },
            { u -> authed(u).body(change("resume-$u", before)).post(resume(team)) },
            { u -> authed(u).delete(method(team, methodId)) },
            { u -> authed(u).get(payment(team, paymentId)) },
            { u -> authed(u).get(payments(team)) },
        )

        calls.forEach { call ->
            call(outsider).then().statusCode(404).body("error.code", equalTo("WORKSPACE_NOT_FOUND"))
            call(team.memberId).then().statusCode(403).body("error.code", equalTo("WORKSPACE_ACCESS_DENIED"))
        }
        assertThat(version(team)).isEqualTo(before)
        assertThat(requireNotNull(methods.findById(methodId)).keyDeletionRequestedAt).isNull()

        val admin = team.adminIds[1]
        authed(admin).get(payments(team)).then().statusCode(200)
        authed(admin).get(payment(team, paymentId)).then().statusCode(200)
        authed(admin).delete(method(team, methodId)).then().statusCode(409)
            .body("error.code", equalTo("BILLING_METHOD_IN_USE"))
        authed(admin).body(change("cancel-admin", before)).post(cancel(team)).then().statusCode(200)
            .body("data.cancelAtPeriodEnd", equalTo(true))
        authed(admin).body(change("resume-admin", version(team))).post(resume(team)).then().statusCode(200)
            .body("data.cancelAtPeriodEnd", equalTo(false))
    }

    private fun version(team: BillingScenario.Team) =
        requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).version

    private fun change(requestKey: String, version: Long) = mapOf(
        "requestKey" to requestKey,
        "expectedVersion" to version,
    )

    private fun resume(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/subscription/resume"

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

    private fun payments(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/payments"

    private fun payment(team: BillingScenario.Team, paymentId: String) =
        "/v1/workspaces/${team.workspaceId}/billing/payments/$paymentId"

    private fun cancel(team: BillingScenario.Team) = "/v1/workspaces/${team.workspaceId}/billing/subscription/cancel"

    private companion object {
        const val MY_PAYMENTS = "/v1/me/billing/payments"
    }
}
