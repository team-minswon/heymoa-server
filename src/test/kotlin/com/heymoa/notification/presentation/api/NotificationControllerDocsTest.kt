package com.heymoa.notification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.NotificationsResult
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.notification.domain.NotificationType
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(NotificationController::class)
class NotificationControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getNotificationsService: GetNotificationsService

    @MockkBean
    private lateinit var markNotificationReadService: MarkNotificationReadService

    @Test
    @WithMockMember
    fun `알림 목록을 조회한다`() {
        every { getNotificationsService(DocsFixtures.MEMBER_ID) } returns NotificationsResult(
            items = listOf(
                NotificationProjection(
                    notificationId = DocsFixtures.NOTIFICATION_ID,
                    type = NotificationType.WORKSPACE_INVITATION,
                    readAt = DocsFixtures.OCCURRED_AT,
                    createdAt = DocsFixtures.OCCURRED_AT,
                    invitationId = DocsFixtures.INVITATION_ID,
                    invitationStatus = WorkspaceInvitationStatus.PENDING,
                    role = WorkspaceMemberRole.MEMBER,
                    workspaceId = DocsFixtures.WORKSPACE_ID,
                    workspaceName = DocsFixtures.WORKSPACE_NAME,
                    inviterName = DocsFixtures.MEMBER_NAME,
                ),
            ),
            unreadCount = 0L,
        )

        mockMvc.perform(get("/v1/notifications").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.notifications[0].notificationId").value(DocsFixtures.NOTIFICATION_ID))
            .andExpect(jsonPath("$.data.notifications[0].invitation.workspaceName").value(DocsFixtures.WORKSPACE_NAME))
            .andExpect(jsonPath("$.data.unreadCount").value(0))
            .andDo(
                document(
                    identifier = "getNotifications_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 목록 조회")
                        .description("현재 사용자의 알림을 최신순으로 최대 50개 조회하고 읽지 않은 알림 개수를 함께 반환한다.")
                        .responseSchema(Schema("NotificationListResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notifications")
                                    .description("알림 목록. 최신순 최대 50개")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.notifications[].notificationId",
                                    "알림 식별자",
                                    DocsFixtures.NOTIFICATION_ID,
                                ),
                                fieldWithPath("data.notifications[].type")
                                    .description("알림 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "WORKSPACE_INVITATION",
                                        enumValues = NotificationType.entries.map { it.name },
                                    ),
                                instantField(
                                    "data.notifications[].readAt",
                                    nullable = true,
                                    description = "알림을 읽은 시각. 읽지 않았다면 null",
                                ),
                                instantField("data.notifications[].createdAt", "알림 생성 시각"),
                                tsidField(
                                    "data.notifications[].invitation.invitationId",
                                    "알림이 가리키는 초대 식별자",
                                    DocsFixtures.INVITATION_ID,
                                ),
                                fieldWithPath("data.notifications[].invitation.status")
                                    .description("초대의 현재 상태")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "PENDING",
                                        enumValues = WorkspaceInvitationStatus.entries.map { it.name },
                                    ),
                                fieldWithPath("data.notifications[].invitation.role")
                                    .description("수락 시 부여될 워크스페이스 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "MEMBER",
                                        enumValues = WorkspaceMemberRole.entries.map { it.name },
                                    ),
                                tsidField(
                                    "data.notifications[].invitation.workspaceId",
                                    "초대된 워크스페이스 식별자",
                                    DocsFixtures.WORKSPACE_ID,
                                ),
                                fieldWithPath("data.notifications[].invitation.workspaceName")
                                    .description("초대된 워크스페이스 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.WORKSPACE_NAME),
                                fieldWithPath("data.notifications[].invitation.inviterName")
                                    .description("초대를 보낸 사용자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.unreadCount")
                                    .description("읽지 않은 알림 개수")
                                    .docsField(JsonFieldType.NUMBER, example = "0", format = "int64"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getNotificationsService(DocsFixtures.MEMBER_ID) }
    }

    @Test
    fun `인증 정보가 없으면 알림 목록 요청을 거부한다`() {
        mockMvc.perform(get("/v1/notifications").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isUnauthorized)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andDo(
                document(
                    identifier = "getNotifications_Unauthorized",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 목록 조회")
                        .description("현재 사용자의 알림을 최신순으로 최대 50개 조회하고 읽지 않은 알림 개수를 함께 반환한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getNotificationsService(any()) }
    }

    @Test
    @WithMockMember
    fun `알림을 읽음 처리한다`() {
        justRun { markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID) }

        mockMvc.perform(
            put("/v1/notifications/{notificationId}/read", DocsFixtures.NOTIFICATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.notificationId").value(DocsFixtures.NOTIFICATION_ID))
            .andDo(
                document(
                    identifier = "markNotificationRead_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 읽음 처리")
                        .description("알림을 읽음 처리한다. 이미 읽은 알림은 처음 읽은 시각을 유지한다.")
                        .responseSchema(Schema("MarkNotificationReadResponse")),
                    snippets = arrayOf(
                        pathParameters(
                            tsidParameter(
                                "notificationId",
                                "읽음 처리할 알림 식별자",
                                DocsFixtures.NOTIFICATION_ID,
                            ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField(
                                    "data.notificationId",
                                    "읽음 처리된 알림 식별자",
                                    DocsFixtures.NOTIFICATION_ID,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `알림 ID 형식이 잘못되면 읽음 처리 요청을 거부한다`() {
        mockMvc.perform(
            put("/v1/notifications/{notificationId}/read", "short-id")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isBadRequest)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "markNotificationRead_BadRequest",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 읽음 처리")
                        .description("알림을 읽음 처리한다. 이미 읽은 알림은 처음 읽은 시각을 유지한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { markNotificationReadService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `본인 알림이 아니면 읽음 처리 요청을 거부한다`() {
        every {
            markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID)
        } throws NotificationNotFoundException()

        mockMvc.perform(
            put("/v1/notifications/{notificationId}/read", DocsFixtures.NOTIFICATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.error.code").value("NOTIFICATION_NOT_FOUND"))
            .andExpect(jsonPath("$.error.message").value("알림을 찾을 수 없습니다."))
            .andDo(
                document(
                    identifier = "markNotificationRead_NotificationNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 읽음 처리")
                        .description("알림을 읽음 처리한다. 이미 읽은 알림은 처음 읽은 시각을 유지한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID) }
    }
}
