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
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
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
        every {
            getNotificationsService(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT, DocsFixtures.NOTIFICATION_ID)
        } returns NotificationsResult(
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
                    expiresAt = DocsFixtures.INVITATION_EXPIRES_AT,
                ),
            ),
            unreadCount = 0L,
            hasMore = false,
        )

        mockMvc.perform(
            get("/v1/notifications")
                .param("afterCreatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterNotificationId", DocsFixtures.NOTIFICATION_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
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
                        .description(
                            "현재 사용자의 알림을 최신순으로 조회한다. 커서는 (createdAt, notificationId) 복합이고 " +
                                "둘을 함께 보낸다 - 한쪽만 보내면 같은 시각의 알림이 조용히 빠진다. " +
                                "읽지 않은 개수는 목록과 같은 조인으로 세므로 뱃지와 목록이 안 갈린다.",
                        )
                        .responseSchema(Schema("NotificationListResponse")),
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName("afterCreatedAt")
                                .description("이 시각보다 **오래된** 것부터. 내림차순이라 커서의 뒤가 과거다")
                                .optional(),
                            parameterWithName("afterNotificationId")
                                .description("커서의 짝. 같은 시각 안에서 이 id 보다 작은 것부터")
                                .optional(),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notifications")
                                    .description("알림 목록. 최신순 한 쪽 최대 50개")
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
                                fieldWithPath("data.notifications[].invitation")
                                    .description("워크스페이스 초대 정보. 모든 알림에 포함된다")
                                    .docsField(JsonFieldType.OBJECT),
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
                                instantField(
                                    "data.notifications[].invitation.expiresAt",
                                    "초대 만료 시각. 지난 뒤에는 수락할 수 없다",
                                ),
                                fieldWithPath("data.notifications[].invitation.inviterName")
                                    .description("초대를 보낸 사용자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.unreadCount")
                                    .description(
                                        "읽지 않은 알림 개수. **목록과 같은 조인**으로 센다 - " +
                                            "전에는 조인 없이 세서, 초대가 지워진 알림이 세어지는데 목록에 안 나와 뱃지가 안 꺼졌다",
                                    )
                                    .docsField(JsonFieldType.NUMBER, example = 0, format = "int64"),
                                fieldWithPath("data.hasMore")
                                    .description("커서 뒤에 더 있나. 총 개수를 세지 않고 한 건 더 읽어 정한다")
                                    .docsField(JsonFieldType.BOOLEAN, example = false),
                                fieldWithPath("data.nextCreatedAt")
                                    .description("다음 요청에 그대로 실을 커서. 더 없으면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        format = "date-time",
                                        example = DocsFixtures.OCCURRED_AT.toString(),
                                    ),
                                fieldWithPath("data.nextNotificationId")
                                    .description("커서의 짝. `createdAt` 만으로는 같은 시각의 알림이 조용히 빠진다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                        example = DocsFixtures.NOTIFICATION_ID,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getNotificationsService(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT, DocsFixtures.NOTIFICATION_ID)
        }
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
                        queryParameters(
                            parameterWithName("afterCreatedAt")
                                .description("이 시각보다 **오래된** 것부터. 내림차순이라 커서의 뒤가 과거다")
                                .optional(),
                            parameterWithName("afterNotificationId")
                                .description("커서의 짝. 같은 시각 안에서 이 id 보다 작은 것부터")
                                .optional(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID) }
    }
}
