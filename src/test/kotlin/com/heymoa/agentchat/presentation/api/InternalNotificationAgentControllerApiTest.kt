package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.domain.AgentWriteOperation
import com.heymoa.notification.application.NotificationRepository
import com.heymoa.support.AbstractApiTest
import com.heymoa.support.fixture.Fixtures
import io.restassured.RestAssured.given
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.jupiter.api.Test

class InternalNotificationAgentControllerApiTest(
    private val fixtures: Fixtures,
    private val notifications: NotificationRepository,
) : AbstractApiTest() {
    @Test
    fun `에이전트가 읽음으로 둔 알림은 읽은 시각이 저장된다`() {
        val t = fixtures.liveTurn()
        val notificationId = requireNotNull(fixtures.invitationNotification(t.userId).id)
        val approvalId = fixtures.toolApproval(t, AgentWriteOperation.NOTIFICATION_READ)

        given().header("X-Internal-Token", "test-internal-token")
            .queryParam("approvalId", approvalId)
            .queryParam("requestedBy", t.userId)
            .put("/internal/v1/notifications/{notificationId}/read", notificationId)
            .then().statusCode(200)
            .body("data.target.kind", equalTo("NOTIFICATION"))
            .body("data.target.id", equalTo(notificationId))

        assertThat(requireNotNull(notifications.findById(notificationId)).readAt).isNotNull()
    }
}
