package com.heymoa.user.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.user.application.ListAdminUsersService
import com.heymoa.user.application.OperatorAccessHandler
import com.heymoa.user.application.dto.AdminUserPage
import com.heymoa.user.application.dto.AdminUserProjection
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AdminUserControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var listAdminUsers: ListAdminUsersService

    @Autowired private lateinit var operators: OperatorAccessHandler

    private val user = AdminUserProjection(
        userId = DocsFixtures.OTHER_MEMBER_ID,
        name = DocsFixtures.MEMBER_NAME,
        email = DocsFixtures.MEMBER_EMAIL,
        language = "ko",
        createdAt = DocsFixtures.OCCURRED_AT,
        firstRecordingAt = DocsFixtures.OCCURRED_AT,
        lastLoginAt = DocsFixtures.OCCURRED_AT,
        lastActiveAt = DocsFixtures.OCCURRED_AT,
        meetingCount = 3,
        lastMeetingAt = DocsFixtures.OCCURRED_AT,
        workspaceCount = 1,
        teamRecorded = true,
        testWorkspaceMember = false,
        emailMuted = false,
        onboardingMailSentAt = DocsFixtures.OCCURRED_AT,
    )

    @Test
    @WithMockMember
    fun `운영자가 사용자 목록을 조회한다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        every {
            listAdminUsers(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT, DocsFixtures.MEMBER_ID, 100)
        } returns AdminUserPage(listOf(user), hasMore = true)

        mockMvc.perform(
            get("/v1/admin/users")
                .param("afterCreatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterUserId", DocsFixtures.MEMBER_ID)
                .param("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.users[0].userId").value(DocsFixtures.OTHER_MEMBER_ID))
            .andExpect(jsonPath("$.data.nextUserId").value(DocsFixtures.OTHER_MEMBER_ID))
            .andDo(
                document(
                    identifier = "listAdminUsers_Success",
                    resourceDetails = resource("AdminUserListResponse"),
                    snippets = arrayOf(
                        queryParameters(*parameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.users").description("사용자 목록. 가입 최신순 한 쪽")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.users[].userId", "사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                                fieldWithPath("data.users[].name").description("이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.users[].email").description("가입 이메일")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_EMAIL),
                                fieldWithPath("data.users[].language").description("화면 언어. 고르지 않았으면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        example = "ko",
                                        enumValues = listOf("ko", "en"),
                                    ),
                                instantField("data.users[].createdAt", "가입 시각"),
                                instantField("data.users[].firstRecordingAt", "처음 녹음을 시작한 시각", nullable = true),
                                instantField("data.users[].lastLoginAt", "마지막 로그인(로그인 세션 생성) 시각", nullable = true),
                                instantField("data.users[].lastActiveAt", "마지막 활동(로그인 세션 갱신) 시각", nullable = true),
                                fieldWithPath("data.users[].meetingCount").description("이 사용자가 시작한 회의 수")
                                    .docsField(JsonFieldType.NUMBER, example = 3, format = "int64"),
                                instantField("data.users[].lastMeetingAt", "이 사용자가 마지막으로 시작한 회의 시각", nullable = true),
                                fieldWithPath("data.users[].workspaceCount").description("소속 워크스페이스 수")
                                    .docsField(JsonFieldType.NUMBER, example = 1, format = "int64"),
                                fieldWithPath("data.users[].teamRecorded")
                                    .description("소속 워크스페이스 어디에든 시작된 회의가 하나라도 있는가")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.users[].testWorkspaceMember").description("시험 워크스페이스 소속인가")
                                    .docsField(JsonFieldType.BOOLEAN, example = false),
                                fieldWithPath("data.users[].emailMuted").description("메일 알림을 모두 껐는가")
                                    .docsField(JsonFieldType.BOOLEAN, example = false),
                                instantField("data.users[].onboardingMailSentAt", "첫 가입 안내 메일을 보낸 시각", nullable = true),
                                fieldWithPath("data.hasMore").description("다음 쪽이 있는가")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                instantField(
                                    "data.nextCreatedAt",
                                    "다음 쪽 커서(afterCreatedAt). 다음 쪽이 없으면 null",
                                    nullable = true,
                                ),
                                tsidField(
                                    "data.nextUserId",
                                    "다음 쪽 커서(afterUserId). 다음 쪽이 없으면 null",
                                    DocsFixtures.OTHER_MEMBER_ID,
                                    nullable = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `쪽 크기가 범위 밖이면 서비스를 부르지 않고 잘못된 요청이다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true

        mockMvc.perform(get("/v1/admin/users").param("limit", "501").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(documentError("listAdminUsers_BadRequest"))

        verify(exactly = 0) { listAdminUsers(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 서비스를 부르지 않고 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        mockMvc.perform(get("/v1/admin/users").param("limit", "501").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(documentError("listAdminUsers_NoResourceFoundException"))

        verify(exactly = 0) { listAdminUsers(any(), any(), any(), any()) }
    }

    private fun resource(responseSchema: String) = resourceDetails().tag("Admin").summary("사용자 목록(운영자)")
        .description(DESCRIPTION)
        .responseSchema(Schema(responseSchema))

    private fun parameters() = arrayOf(
        parameterWithName("afterCreatedAt")
            .description("이 가입 시각보다 **먼저** 가입한 사용자부터. afterUserId 와 함께 보낸다")
            .docsParameter(optional = true, format = "date-time"),
        parameterWithName("afterUserId")
            .description("커서의 짝. 같은 가입 시각 안에서 이 id 보다 작은 것부터")
            .docsParameter(optional = true, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("limit")
            .description("쪽당 항목 수. 없으면 100")
            .docsParameter(optional = true, example = 100, minimum = 1, maximum = 500),
    )

    private fun documentError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource("AppErrorResponse"),
        snippets = arrayOf(
            queryParameters(*parameters()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private companion object {
        const val DESCRIPTION =
            "탈퇴하지 않은 사용자를 가입 최신순으로 준다. 로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 " +
                "이 서버에 없는 경로와 같은 404(NOT_FOUND)다."
    }
}
