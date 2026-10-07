package com.heymoa.notification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentWriteFields
import com.heymoa.support.docs.agentWriteQueryParameters
import com.heymoa.support.docs.agentWriteResource
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalNotificationAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var markNotificationReadService: MarkNotificationReadService

    private val notification = DocsFixtures.NOTIFICATION_ID
    private val user = DocsFixtures.MEMBER_ID
    private val description = "요청자의 알림을 읽음으로 둔다. 이미 읽은 알림이면 그대로 둔다. 남의 알림은 없는 알림과 같다."

    @Test
    fun `에이전트가 승인받은 알림을 읽음으로 둔다`() {
        justRun { markNotificationReadService(notification, user) }

        performWrite()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.data.notificationId").value(notification))
            .andExpect(jsonPath("$.data.target.kind").value("NOTIFICATION"))
            .andDo(
                document(
                    identifier = "markAgentNotificationRead_Success",
                    resourceDetails = agentWriteResource(
                        "에이전트용 알림 읽음 처리",
                        description,
                        "AgentWriteMarkNotificationReadResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(notificationParameter()),
                        agentWriteQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.data.notificationId", "읽음으로 둔 알림의 13자리 TSID", notification),
                                *agentWriteFields(AgentWriteTargetKind.NOTIFICATION, notification).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
        verify(exactly = 1) { markNotificationReadService(notification, user) }
    }

    @Test
    fun `에이전트가 없는 알림을 읽음으로 두면 찾을 수 없다`() {
        every { markNotificationReadService(notification, user) } throws NotificationNotFoundException()

        performWrite()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOTIFICATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "markAgentNotificationRead_NotificationNotFoundException",
                    resourceDetails = agentWriteResource("에이전트용 알림 읽음 처리", description, "AppErrorResponse"),
                    snippets = arrayOf(
                        pathParameters(notificationParameter()),
                        agentWriteQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun performWrite(): ResultActions = mockMvc.perform(
        put("/internal/v1/notifications/{notificationId}/read", notification)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .queryParam("approvalId", DocsFixtures.AGENT_APPROVAL_ID)
            .queryParam("requestedBy", user)
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun notificationParameter() = tsidParameter("notificationId", "알림의 13자리 TSID", notification)
}
