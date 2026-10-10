package com.heymoa.agentchat.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.heymoa.support.docs.AGENT_TOKEN
import com.heymoa.support.docs.AGENT_TOKEN_HEADER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.agentReadQueryParameters
import com.heymoa.support.docs.agentReadResource
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.GetWorkspaceGuestsService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.application.dto.WorkspaceMemberProjection
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.presentation.api.WorkspaceGuestDocumentation
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class InternalWorkspaceAgentControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getWorkspaceMembersService: GetWorkspaceMembersService

    @Autowired
    private lateinit var getWorkspaceGuestsService: GetWorkspaceGuestsService

    private val workspace = DocsFixtures.WORKSPACE_ID
    private val user = DocsFixtures.MEMBER_ID
    private val membersDescription = "워크스페이스 멤버 목록을 가입순으로 조회한다. 공개 경로와 달리 email 을 내주지 않는다."
    private val guestsDescription = "워크스페이스가 소유한 계정 없는 참여자 목록을 이름 오름차순으로 조회한다."

    @Test
    fun `에이전트가 워크스페이스 멤버 목록을 읽고 응답에 이메일이 없다`() {
        every { getWorkspaceMembersService(workspace, user) } returns listOf(
            WorkspaceMemberProjection(
                userId = user,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                image = "https://cdn.heymoa.com/profiles/member.png",
                role = WorkspaceMemberRole.ADMIN,
                joinedAt = DocsFixtures.OCCURRED_AT,
            ),
        )

        performRead("members")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.members[0].userId").value(user))
            .andExpect(jsonPath("$.data.members[0].email").doesNotExist())
            .andDo(
                document(
                    identifier = "getAgentWorkspaceMembers_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 워크스페이스 멤버 목록 조회",
                        membersDescription,
                        "InternalWorkspaceMemberListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.members")
                                    .description("멤버 목록. 가입순 정렬")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.members[].userId", "멤버 사용자 식별자", user),
                                fieldWithPath("data.members[].name")
                                    .description("멤버 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.members[].image")
                                    .description("멤버 프로필 이미지 URL. 등록되지 않은 경우 null")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        nullable = true,
                                        example = "https://cdn.heymoa.com/profiles/member.png",
                                        format = "uri",
                                    ),
                                fieldWithPath("data.members[].role")
                                    .description("워크스페이스 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "ADMIN",
                                        enumValues = WorkspaceMemberRole.entries.map { it.name },
                                    ),
                                instantField("data.members[].joinedAt", "워크스페이스 가입 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceMembersService(workspace, user) }
    }

    @Test
    fun `멤버가 아닌 요청자의 멤버 읽기는 워크스페이스를 찾을 수 없다`() {
        every { getWorkspaceMembersService(workspace, user) } throws WorkspaceNotFoundException()

        performRead("members")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentWorkspaceMembers_WorkspaceNotFoundException",
                    resourceDetails = agentReadResource(
                        "에이전트용 워크스페이스 멤버 목록 조회",
                        membersDescription,
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    fun `에이전트가 임시 참여자 목록을 읽는다`() {
        every { getWorkspaceGuestsService(workspace, user) } returns WorkspaceGuestListPage(
            listOf(
                WorkspaceGuestProjection(
                    guestId = DocsFixtures.GUEST_ID,
                    displayName = DocsFixtures.GUEST_NAME,
                    noteCount = 3,
                    createdAt = DocsFixtures.OCCURRED_AT,
                ),
            ),
            totalCount = 1,
            hasMore = false,
            nextCursor = null,
        )

        performRead("guests")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.guests[0].guestId").value(DocsFixtures.GUEST_ID))
            .andExpect(jsonPath("$.data.totalCount").value(1))
            .andExpect(jsonPath("$.data.hasMore").value(false))
            .andDo(
                document(
                    identifier = "getAgentWorkspaceGuests_Success",
                    resourceDetails = agentReadResource(
                        "에이전트용 임시 참여자 목록 조회",
                        guestsDescription,
                        "WorkspaceGuestListResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        agentReadQueryParameters(),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.guests")
                                    .description("임시 참여자 목록. 이름 오름차순이다. 없으면 빈 배열")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.guests[].guestId", "임시 참여자의 13자리 TSID", DocsFixtures.GUEST_ID),
                                fieldWithPath("data.guests[].displayName")
                                    .description("임시 참여자 이름. 같은 이름이 여럿일 수 있다")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.GUEST_NAME),
                                fieldWithPath("data.guests[].noteCount")
                                    .description("이 임시 참여자가 참여자로 들어가 있는 회의 수")
                                    .docsField(JsonFieldType.NUMBER, example = 3, format = "int64", minimum = 0),
                                instantField("data.guests[].createdAt", "임시 참여자가 만들어진 시각"),
                                *WorkspaceGuestDocumentation.pagingResponseFields().toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceGuestsService(workspace, user) }
    }

    @Test
    fun `읽기 쿼리 파라미터가 빠지면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            get("/internal/v1/workspaces/{workspaceId}/members", workspace)
                .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
                .param("requestedBy", user),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { getWorkspaceMembersService(any(), any()) }
    }

    private fun performRead(path: String): ResultActions = mockMvc.perform(
        get("/internal/v1/workspaces/{workspaceId}/$path", workspace)
            .header(AGENT_TOKEN_HEADER, AGENT_TOKEN)
            .param("requestedBy", user)
            .param("turnId", DocsFixtures.AGENT_TURN_ID)
            .accept(MediaType.APPLICATION_JSON),
    )

    /** 공개 경로와 같은 응답 모양입니다. 에이전트 경로는 `limit` 을 받지 않아 전건이고 `hasMore` 는 늘 false 입니다. */
    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", workspace)
}
