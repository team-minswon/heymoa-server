package com.heymoa.notification.presentation.api

import com.heymoa.billing.application.RunBillingRenewalTickService
import com.heymoa.billing.application.RunBillingTickService
import com.heymoa.billing.application.SubscriptionRepository
import com.heymoa.billing.application.invoke
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.billing.BillingScenario
import com.heymoa.support.billing.ScriptedBillingProvider
import com.heymoa.user.application.UserRepository
import io.restassured.RestAssured.given
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.hasSize
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Duration

class NotificationControllerApiTest(
    private val scenario: BillingScenario,
    private val runBillingTickService: RunBillingTickService,
    private val runBillingRenewalTickService: RunBillingRenewalTickService,
    private val subscriptions: SubscriptionRepository,
    private val users: UserRepository,
    private val pg: ScriptedBillingProvider,
) : AbstractApiTest() {
    @BeforeEach
    fun reset() = pg.reset()

    @AfterEach
    fun verifyPg() = pg.verifyNoCallInTransaction()

    @Test
    fun `갱신 거절의 미납 알림과 유예 끝 종료 알림은 schema 2 목록에만 공간 id와 이름을 싣고 나간다`() {
        val team = scenario.team()
        scenario.completed(team)
        runBillingTickService()
        val end = requireNotNull(requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId)).currentPeriod).end
        pg.nextCharge(ScriptedBillingProvider.Charge.DECLINE)
        runBillingRenewalTickService(end)
        runBillingTickService(end + Duration.ofSeconds(1))
        authed(team.adminId).queryParam("schema", 2).get("/v1/notifications").then().statusCode(200)
            .body("data.notifications", hasSize<Any>(1))
            .body("data.notifications[0].type", equalTo("SUBSCRIPTION_PAYMENT_DECLINED"))
            .body("data.notifications[0].payload.workspaceId", equalTo(team.workspaceId))
        val pastDue = requireNotNull(subscriptions.findByWorkspaceId(team.workspaceId))
        runBillingRenewalTickService(requireNotNull(pastDue.pastDueEndsAt))

        authed(team.adminId).queryParam("schema", 2).get("/v1/notifications").then().statusCode(200)
            .body("data.notifications", hasSize<Any>(2))
            .body("data.notifications[0].type", equalTo("SUBSCRIPTION_ENDED_UNPAID"))
            .body("data.notifications[0].payload.workspaceId", equalTo(team.workspaceId))
            .body("data.notifications[0].payload.workspaceName", equalTo(team.name))
            .body("data.unreadCount", equalTo(2))
        // 새 종류를 모르는 옛 클라이언트에게는 내지 않는다
        authed(team.adminId).get("/v1/notifications").then().statusCode(200)
            .body("data.notifications", hasSize<Any>(0))
        authed(team.memberId).queryParam("schema", 2).get("/v1/notifications").then().statusCode(200)
            .body("data.notifications", hasSize<Any>(0))
    }

    private fun authed(userId: String) =
        given().cookie(cookieName(), accessToken(requireNotNull(users.findById(userId))))
}
