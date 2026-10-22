package com.heymoa.notification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.GetUnreadNotificationCountService
import com.heymoa.notification.application.MarkAllNotificationsReadService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.application.dto.NotificationProjection
import com.heymoa.notification.application.dto.NotificationsResult
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.notification.domain.NotificationType
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.mockk.every
import io.mockk.justRun
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class NotificationControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getNotificationsService: GetNotificationsService

    @Autowired
    private lateinit var markNotificationReadService: MarkNotificationReadService

    @Autowired
    private lateinit var getUnreadNotificationCountService: GetUnreadNotificationCountService

    @Autowired
    private lateinit var markAllNotificationsReadService: MarkAllNotificationsReadService

    private val listDescription =
        "현재 사용자의 알림을 최신순으로 조회한다. 커서는 (createdAt, notificationId) 복합이고 " +
            "둘을 함께 보낸다 - 한쪽만 보내면 같은 시각의 알림이 조용히 빠진다. 필터는 쪽을 자르기 전에 서버가 적용한다. " +
            "알림은 원본(초대 등)이 지워져도 남는다. `schema` 표식이 없는 요청(옛 web)은 원본이 살아 있는 초대 알림만 받는다."

    private fun payloadField(name: String, type: JsonFieldType, description: String, example: Any?): FieldDescriptor =
        fieldWithPath("data.notifications[].payload.$name")
            .description(description)
            .docsField(type, optional = true, nullable = true, contractRequired = true, example = example)

    @Test
    @WithMockMember
    fun `알림 목록을 조회한다`() {
        every {
            getNotificationsService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OCCURRED_AT,
                DocsFixtures.NOTIFICATION_ID,
                20,
                NotificationFilter.ACTION_REQUIRED,
                true,
            )
        } returns NotificationsResult(
            items = listOf(
                NotificationProjection(
                    notificationId = DocsFixtures.NOTIFICATION_ID,
                    type = NotificationType.WORKSPACE_INVITATION,
                    readAt = DocsFixtures.OCCURRED_AT,
                    createdAt = DocsFixtures.OCCURRED_AT,
                    payload = mapOf(
                        "invitationId" to DocsFixtures.INVITATION_ID,
                        "workspaceId" to DocsFixtures.WORKSPACE_ID,
                        "workspaceName" to DocsFixtures.WORKSPACE_NAME,
                        "inviterUserId" to DocsFixtures.MEMBER_ID,
                    ),
                    invitation = NotificationProjection.Invitation(
                        invitationId = DocsFixtures.INVITATION_ID,
                        status = WorkspaceInvitationStatus.PENDING,
                        role = WorkspaceMemberRole.MEMBER,
                        workspaceId = DocsFixtures.WORKSPACE_ID,
                        workspaceName = DocsFixtures.WORKSPACE_NAME,
                        inviterName = DocsFixtures.MEMBER_NAME,
                        expiresAt = DocsFixtures.INVITATION_EXPIRES_AT,
                    ),
                ),
            ),
            unreadCount = 0L,
            hasMore = false,
            serverTime = DocsFixtures.OCCURRED_AT,
        )

        mockMvc.perform(
            get("/v1/notifications")
                .param("afterCreatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterNotificationId", DocsFixtures.NOTIFICATION_ID)
                .param("limit", "20")
                .param("filter", "ACTION_REQUIRED")
                .param("schema", "2")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.notifications[0].notificationId").value(DocsFixtures.NOTIFICATION_ID))
            .andExpect(jsonPath("$.data.notifications[0].invitation.workspaceName").value(DocsFixtures.WORKSPACE_NAME))
            .andExpect(jsonPath("$.data.notifications[0].payload.workspaceName").value(DocsFixtures.WORKSPACE_NAME))
            .andExpect(jsonPath("$.data.unreadCount").value(0))
            .andDo(
                document(
                    identifier = "getNotifications_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 목록 조회")
                        .description(listDescription)
                        .responseSchema(Schema("NotificationListResponse")),
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName("afterCreatedAt")
                                .description("이 시각보다 **오래된** 것부터. 내림차순이라 커서의 뒤가 과거다")
                                .optional(),
                            parameterWithName("afterNotificationId")
                                .description("커서의 짝. 같은 시각 안에서 이 id 보다 작은 것부터")
                                .optional(),
                            parameterWithName("limit")
                                .description("쪽당 항목 수. 없으면 50")
                                .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
                            parameterWithName("filter")
                                .description(
                                    "ALL(기본)·UNREAD(안 읽음)·ACTION_REQUIRED(대기 중이고 만료되지 않은 초대). " +
                                        "쪽을 자르기 전에 서버가 거른다",
                                )
                                .docsParameter(
                                    optional = true,
                                    example = "ACTION_REQUIRED",
                                    enumValues = NotificationFilter.entries.map { it.name },
                                ),
                            parameterWithName("schema")
                                .description(
                                    "응답 스키마 표식. 2 이상이면 초대 밖의 종류와 원본이 지워진 초대 알림(invitation 이 null)도 " +
                                        "목록과 개수에 넣는다. 없으면 원본이 살아 있는 초대 알림만 받는다(옛 web)",
                                )
                                .docsParameter(optional = true, example = 2),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.notifications")
                                    .description("알림 목록. 최신순 한 쪽 최대 limit 개")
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
                                    .description(
                                        "워크스페이스 초대 정보(살아 있는 값). 초대 알림이고 원본이 남아 있을 때만 있다. " +
                                            "schema 표식이 없는 요청에는 늘 있다",
                                    )
                                    .docsField(
                                        JsonFieldType.OBJECT,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                    ),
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
                                fieldWithPath("data.notifications[].payload")
                                    .description(
                                        "알림을 만든 순간의 표시용 값. 종류마다 채워지는 칸이 다르고 나머지는 null 이다. " +
                                            "문장·사람 이름은 없다. 오래된 알림은 payload 가 null 일 수 있다",
                                    )
                                    .docsField(
                                        JsonFieldType.OBJECT,
                                        optional = true,
                                        nullable = true,
                                        contractRequired = true,
                                    ),
                                payloadField(
                                    "workspaceId",
                                    JsonFieldType.STRING,
                                    "워크스페이스 식별자",
                                    DocsFixtures.WORKSPACE_ID,
                                ),
                                payloadField(
                                    "workspaceName",
                                    JsonFieldType.STRING,
                                    "알림을 만든 순간의 워크스페이스 이름",
                                    DocsFixtures.WORKSPACE_NAME,
                                ),
                                payloadField(
                                    "invitationId",
                                    JsonFieldType.STRING,
                                    "초대 식별자(초대 알림)",
                                    DocsFixtures.INVITATION_ID,
                                ),
                                payloadField(
                                    "inviterUserId",
                                    JsonFieldType.STRING,
                                    "초대한 사용자 식별자(초대 알림). 이름은 싣지 않는다",
                                    DocsFixtures.MEMBER_ID,
                                ),
                                payloadField("noteId", JsonFieldType.STRING, "노트 식별자(검토 결과 준비 알림)", null),
                                payloadField(
                                    "noteTitle",
                                    JsonFieldType.STRING,
                                    "알림을 만든 순간의 노트 제목(검토 결과 준비 알림)",
                                    null,
                                ),
                                payloadField(
                                    "autoEnded",
                                    JsonFieldType.BOOLEAN,
                                    "시스템이 자동 종료한 회의인가(검토 결과 준비 알림)",
                                    null,
                                ),
                                payloadField(
                                    "pausedBusinessDays",
                                    JsonFieldType.NUMBER,
                                    "자동 종료 전 중지된 영업일 수(자동 종료일 때만)",
                                    null,
                                ),
                                payloadField("feedbackId", JsonFieldType.STRING, "답변이 등록된 문의 식별자(문의 답변 알림)", null),
                                fieldWithPath("data.unreadCount")
                                    .description(
                                        "읽지 않은 알림 개수. **목록과 같은 기준**으로 센다(schema 표식 포함) - " +
                                            "셀 수 있는 것과 보여줄 수 있는 것이 다르면 뱃지가 안 꺼진다",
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
                                instantField(
                                    "data.serverTime",
                                    "이 목록을 읽은 서버 시각. 모두 읽음(PUT /v1/notifications/read)의 upTo 로 그대로 보낸다",
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getNotificationsService(
                DocsFixtures.MEMBER_ID,
                DocsFixtures.OCCURRED_AT,
                DocsFixtures.NOTIFICATION_ID,
                20,
                NotificationFilter.ACTION_REQUIRED,
                true,
            )
        }
    }

    @Test
    @WithMockMember
    fun `알림 목록의 쪽 크기나 필터가 잘못되면 잘못된 요청을 응답한다`() {
        listOf("limit" to "0", "limit" to "101", "filter" to "READ").forEach { (name, value) ->
            mockMvc.perform(get("/v1/notifications").param(name, value).accept(MediaType.APPLICATION_JSON))
                .andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getNotificationsService(any(), any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `안 읽은 알림 개수를 조회한다`() {
        every { getUnreadNotificationCountService(DocsFixtures.MEMBER_ID, true) } returns 3L

        mockMvc.perform(get("/v1/notifications/unread-count").param("schema", "2").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.unreadCount").value(3))
            .andDo(
                document(
                    identifier = "getUnreadNotificationCount_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("안 읽은 알림 개수 조회")
                        .description("안 읽은 알림 개수만 돌려준다. 목록(GET /v1/notifications)과 같은 기준으로 센다.")
                        .responseSchema(Schema("UnreadNotificationCountResponse")),
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName("schema")
                                .description("응답 스키마 표식. 목록의 schema 와 같은 뜻이다")
                                .docsParameter(optional = true, example = 2),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.unreadCount")
                                    .description("읽지 않은 알림 개수")
                                    .docsField(JsonFieldType.NUMBER, example = 3, format = "int64"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getUnreadNotificationCountService(DocsFixtures.MEMBER_ID, true) }
    }

    @Test
    @WithMockMember
    fun `기준 시각까지 만든 알림을 모두 읽음 처리한다`() {
        every { markAllNotificationsReadService(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT) } returns 2

        mockMvc.perform(
            put("/v1/notifications/read")
                .contentType(MediaType.APPLICATION_JSON)
                .content("""{"upTo":"${DocsFixtures.OCCURRED_AT}"}""")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.readCount").value(2))
            .andDo(
                document(
                    identifier = "markAllNotificationsRead_Success",
                    resourceDetails = resourceDetails()
                        .tag("Notifications")
                        .summary("알림 모두 읽음 처리")
                        .description(
                            "upTo(목록 응답의 serverTime)까지 만든 내 알림을 읽음으로 바꾼다. 그 뒤에 도착한 알림은 읽음이 되지 않는다. " +
                                "이미 읽은 알림은 건드리지 않으므로 두 번 불러도 상태가 같다.",
                        )
                        .requestSchema(Schema("MarkAllNotificationsReadRequest"))
                        .responseSchema(Schema("MarkAllNotificationsReadResponse")),
                    snippets = arrayOf(
                        requestFields(
                            instantField("upTo", "기준 시각. 목록 응답의 serverTime 을 그대로 보낸다. 지금보다 뒤면 지금으로 본다"),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.readCount")
                                    .description("이번 요청으로 읽음이 된 알림 수. 이미 모두 읽었으면 0")
                                    .docsField(JsonFieldType.NUMBER, example = 2, format = "int32"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { markAllNotificationsReadService(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT) }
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
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { markNotificationReadService(DocsFixtures.NOTIFICATION_ID, DocsFixtures.MEMBER_ID) }
    }
}
