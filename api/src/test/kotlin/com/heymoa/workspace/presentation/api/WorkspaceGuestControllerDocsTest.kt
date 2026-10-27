package com.heymoa.workspace.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.CreateWorkspaceGuestService
import com.heymoa.workspace.application.DeleteWorkspaceGuestService
import com.heymoa.workspace.application.GetWorkspaceGuestsService
import com.heymoa.workspace.application.LinkWorkspaceGuestService
import com.heymoa.workspace.application.PreviewWorkspaceGuestLinkService
import com.heymoa.workspace.application.RenameWorkspaceGuestService
import com.heymoa.workspace.application.dto.GuestLinkNote
import com.heymoa.workspace.application.dto.GuestLinkResult
import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.application.dto.WorkspaceGuestListPage
import com.heymoa.workspace.application.dto.WorkspaceGuestProjection
import com.heymoa.workspace.application.exception.ConcurrentGuestLinkException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceGuest
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class WorkspaceGuestControllerDocsTest : AbstractDocsTest() {
    private companion object {
        const val AFFECTED_NOTE_COUNT = 3L
        const val LIST_SUMMARY = "워크스페이스 임시 참여자 목록 조회"
        const val LIST_DESCRIPTION =
            "워크스페이스가 소유한 계정 없는 참여자 목록을 이름 오름차순으로 조회한다. 참석자 후보와 화자 지정 후보를 세우는 데 " +
                "쓰이므로 멤버 누구나 부를 수 있다. noteCount는 그 임시 참여자가 참여자로 들어가 있는 회의 수이고, " +
                "삭제 전에 무엇을 잃는지 보여주는 값이다. 이름이 같은 임시 참여자가 여럿 있을 수 있다."
        const val CHANGED_COUNT = 4L
        const val LINK_SUMMARY = "임시 참여자와 계정 연동"
        const val PREVIEW_SUMMARY = "임시 참여자 연동 미리보기"
        const val LINK_DESCRIPTION =
            "임시 참여자를 워크스페이스 멤버 한 명과 잇는다. **되돌릴 수 없다** - 그 사람이 나온 모든 회의록의 참여 기록이 " +
                "그 계정 것이 되고, 참여 기록 식별자를 유지하므로 화자 연결은 풀리지 않는다. **건너뛰는 회의가 없다** - " +
                "그 계정이 같은 회의에서 이미 다른 화자에 붙어 있어도 두 화자를 그대로 들고 합친다. 한 사람이 여러 화자를 " +
                "맡을 수 있게 되면서 사람이 판단할 것이 없어졌다. ADMIN만 부를 수 있고, 실행하면 임시 참여자 자체가 사라진다."
        const val PREVIEW_DESCRIPTION =
            "연동하면 어느 회의가 바뀌는지 미리 본다. **아무것도 바꾸지 않으며** 여러 번 불러도 된다. " +
                "응답 모양이 실행과 같아서 사람이 확인한 것과 일어난 일을 맞춰 볼 수 있다. 개수는 언제나 정확하고 " +
                "목록은 100건에서 자르므로, 개수와 목록 길이가 다르면 잘린 것이다."
        const val RENAME_SUMMARY = "워크스페이스 임시 참여자 이름 변경"
        const val RENAME_DESCRIPTION =
            "임시 참여자의 이름을 고친다. 같은 행의 이름만 바뀌므로 참석자 연결과 화자 지정은 그대로 유지된다. " +
                "ADMIN만 부를 수 있고, 같은 이름의 임시 참여자를 허용한다(만들 때와 같다). " +
                "이름은 앞뒤 공백을 지우고 1~100자여야 하며, 응답은 목록 항목과 같은 모양이다."
        const val CREATE_SUMMARY = "워크스페이스 임시 참여자 생성"
        const val CREATE_DESCRIPTION =
            "계정 없는 임시 참여자를 어느 회의에도 붙이지 않고 만든다. 멤버 누구나 부를 수 있고(회의의 참여자 추가와 같은 권한), " +
                "같은 이름의 임시 참여자를 허용한다. 이름은 앞뒤 공백을 지우고 1~100자여야 하며, 응답은 목록 항목과 같은 모양이고 " +
                "noteCount 는 0이다. 회의에 넣으면서 만들려면 /v1/notes/{noteId}/participants/guests 를 쓴다."
        const val DELETE_SUMMARY = "워크스페이스 임시 참여자 삭제"
        const val DELETE_DESCRIPTION =
            "임시 참여자를 지운다. **되돌릴 수 없다** - 그 사람의 회의 참여 기록과 거기 붙어 있던 화자 연결이 함께 사라진다. " +
                "ADMIN만 부를 수 있고, 응답으로 실제 참여 기록이 사라진 회의 수를 돌려준다."
    }

    @Autowired
    private lateinit var getWorkspaceGuestsService: GetWorkspaceGuestsService

    @Autowired
    private lateinit var createWorkspaceGuestService: CreateWorkspaceGuestService

    @Autowired
    private lateinit var renameWorkspaceGuestService: RenameWorkspaceGuestService

    @Autowired
    private lateinit var deleteWorkspaceGuestService: DeleteWorkspaceGuestService

    @Autowired
    private lateinit var previewWorkspaceGuestLinkService: PreviewWorkspaceGuestLinkService

    @Autowired
    private lateinit var linkWorkspaceGuestService: LinkWorkspaceGuestService

    @Test
    @WithMockMember
    fun `임시 참여자 목록을 조회한다`() {
        every {
            getWorkspaceGuestsService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                20,
                "가나다",
                DocsFixtures.GUEST_ID,
            )
        } returns WorkspaceGuestListPage(
            listOf(
                WorkspaceGuestProjection(
                    guestId = DocsFixtures.GUEST_ID,
                    displayName = DocsFixtures.GUEST_NAME,
                    noteCount = AFFECTED_NOTE_COUNT,
                    createdAt = DocsFixtures.OCCURRED_AT,
                ),
            ),
            totalCount = 57,
            hasMore = true,
            nextCursor = WorkspaceGuestCursor(DocsFixtures.GUEST_NAME, DocsFixtures.GUEST_ID),
        )

        performList {
            param("limit", "20").param("afterDisplayName", "가나다").param("afterGuestId", DocsFixtures.GUEST_ID)
        }
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.guests[0].guestId").value(DocsFixtures.GUEST_ID))
            .andExpect(jsonPath("$.data.guests[0].noteCount").value(AFFECTED_NOTE_COUNT))
            .andExpect(jsonPath("$.data.totalCount").value(57))
            .andExpect(jsonPath("$.data.hasMore").value(true))
            .andExpect(jsonPath("$.data.nextDisplayName").value(DocsFixtures.GUEST_NAME))
            .andExpect(jsonPath("$.data.nextGuestId").value(DocsFixtures.GUEST_ID))
            .andDo(
                document(
                    identifier = "getWorkspaceGuests_Success",
                    resourceDetails = listResource(Schema("WorkspaceGuestListResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        queryParameters(*pagingParameters().toTypedArray()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                *WorkspaceGuestDocumentation.pagingResponseFields().toTypedArray(),
                                *guestFields().toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            getWorkspaceGuestsService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                20,
                "가나다",
                DocsFixtures.GUEST_ID,
            )
        }
    }

    @Test
    @WithMockMember
    fun `임시 참여자가 하나도 없으면 빈 배열이다`() {
        every { getWorkspaceGuestsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns
            WorkspaceGuestListPage(emptyList(), 0, false, null)

        // 빈 상태는 오류가 아닙니다. 한 명도 없는 것이 정상이라 화면이 오류로 그리면 안 됩니다.
        performList()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.guests").isEmpty)
    }

    @Test
    @WithMockMember
    fun `임시 참여자 목록의 쪽 크기가 범위를 벗어나면 잘못된 요청을 응답한다`() {
        listOf("0", "101").forEach { limit ->
            performList { param("limit", limit) }.andExpect(status().isBadRequest)
        }

        verify(exactly = 0) { getWorkspaceGuestsService(any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 임시 참여자 목록을 볼 수 없다`() {
        every { getWorkspaceGuestsService(any(), any(), any(), any(), any()) } throws WorkspaceNotFoundException()

        performList().andDocumentListError("WORKSPACE_NOT_FOUND", "WorkspaceNotFoundException")
    }

    @Test
    @WithMockMember
    fun `임시 참여자를 지우고 영향받은 회의 수를 돌려준다`() {
        every {
            deleteWorkspaceGuestService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, DocsFixtures.GUEST_ID)
        } returns AFFECTED_NOTE_COUNT

        performDelete()
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.affectedNoteCount").value(AFFECTED_NOTE_COUNT))
            .andDo(
                document(
                    identifier = "deleteWorkspaceGuest_Success",
                    resourceDetails = deleteResource(Schema("DeleteWorkspaceGuestResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), guestIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.affectedNoteCount")
                                    .description("참여 기록과 화자 연결이 실제로 사라진 회의 수")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = AFFECTED_NOTE_COUNT,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            deleteWorkspaceGuestService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, DocsFixtures.GUEST_ID)
        }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 임시 참여자를 지울 수 없다`() {
        every { deleteWorkspaceGuestService(any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performDelete()
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(deleteErrorDocument("WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `없는 임시 참여자는 지울 수 없다`() {
        every { deleteWorkspaceGuestService(any(), any(), any()) } throws WorkspaceGuestNotFoundException()

        performDelete()
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_GUEST_NOT_FOUND"))
            .andDo(deleteErrorDocument("WorkspaceGuestNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `회의 없이 임시 참여자를 만들고 만든 항목을 돌려준다`() {
        every {
            createWorkspaceGuestService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, DocsFixtures.GUEST_NAME)
        } returns WorkspaceGuestProjection(
            guestId = DocsFixtures.GUEST_ID,
            displayName = DocsFixtures.GUEST_NAME,
            noteCount = 0,
            createdAt = DocsFixtures.OCCURRED_AT,
        )

        performCreate(renameBody(DocsFixtures.GUEST_NAME))
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.guestId").value(DocsFixtures.GUEST_ID))
            .andExpect(jsonPath("$.data.noteCount").value(0))
            .andDo(
                document(
                    identifier = "createWorkspaceGuest_Success",
                    resourceDetails = createResource(Schema("WorkspaceGuestResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(createRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.guestId", "임시 참여자의 13자리 TSID", DocsFixtures.GUEST_ID),
                                fieldWithPath("data.displayName")
                                    .description("저장된 임시 참여자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.GUEST_NAME),
                                fieldWithPath("data.noteCount")
                                    .description("이 임시 참여자가 참여자로 들어가 있는 회의 수. 방금 만들어 0이다")
                                    .docsField(JsonFieldType.NUMBER, example = 0, format = "int64", minimum = 0),
                                instantField("data.createdAt", "임시 참여자가 만들어진 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `빈 이름이나 상한을 넘는 이름으로는 임시 참여자를 만들지 않는다`() {
        performCreate(renameBody(" "))
            .andExpect(status().isBadRequest)
            .andDo(createErrorDocument("BadRequest"))
        performCreate(
            renameBody("가".repeat(WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH + 1)),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { createWorkspaceGuestService(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 임시 참여자를 만들 수 없다`() {
        every { createWorkspaceGuestService(any(), any(), any()) } throws WorkspaceNotFoundException()

        performCreate(renameBody(DocsFixtures.GUEST_NAME))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(createErrorDocument("WorkspaceNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `임시 참여자 이름을 바꾸고 바뀐 항목을 돌려준다`() {
        every {
            renameWorkspaceGuestService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.GUEST_ID,
                DocsFixtures.GUEST_NAME,
            )
        } returns WorkspaceGuestProjection(
            guestId = DocsFixtures.GUEST_ID,
            displayName = DocsFixtures.GUEST_NAME,
            noteCount = AFFECTED_NOTE_COUNT,
            createdAt = DocsFixtures.OCCURRED_AT,
        )

        performRename(renameBody(DocsFixtures.GUEST_NAME))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.guestId").value(DocsFixtures.GUEST_ID))
            .andExpect(jsonPath("$.data.displayName").value(DocsFixtures.GUEST_NAME))
            .andExpect(jsonPath("$.data.noteCount").value(AFFECTED_NOTE_COUNT))
            .andDo(
                document(
                    identifier = "renameWorkspaceGuest_Success",
                    resourceDetails = renameResource(Schema("WorkspaceGuestResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), guestIdParameter()),
                        requestFields(renameRequestField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.guestId", "임시 참여자의 13자리 TSID", DocsFixtures.GUEST_ID),
                                fieldWithPath("data.displayName")
                                    .description("바뀐 임시 참여자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.GUEST_NAME),
                                fieldWithPath("data.noteCount")
                                    .description("이 임시 참여자가 참여자로 들어가 있는 회의 수")
                                    .docsField(
                                        JsonFieldType.NUMBER,
                                        example = AFFECTED_NOTE_COUNT,
                                        format = "int64",
                                        minimum = 0,
                                    ),
                                instantField("data.createdAt", "임시 참여자가 만들어진 시각"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { renameWorkspaceGuestService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `빈 이름이나 상한을 넘는 이름은 서비스에 닿기 전에 거절한다`() {
        performRename(renameBody(" "))
            .andExpect(status().isBadRequest)
            .andDo(renameErrorDocument("BadRequest"))
        performRename(
            renameBody("가".repeat(WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH + 1)),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { renameWorkspaceGuestService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 임시 참여자 이름을 바꿀 수 없다`() {
        every { renameWorkspaceGuestService(any(), any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performRename(renameBody(DocsFixtures.GUEST_NAME))
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(renameErrorDocument("WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `없는 임시 참여자는 이름을 바꿀 수 없다`() {
        every { renameWorkspaceGuestService(any(), any(), any(), any()) } throws WorkspaceGuestNotFoundException()

        performRename(renameBody(DocsFixtures.GUEST_NAME))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_GUEST_NOT_FOUND"))
            .andDo(renameErrorDocument("WorkspaceGuestNotFoundException"))
    }

    private fun renameBody(displayName: String): String =
        objectMapper.writeValueAsString(mapOf("displayName" to displayName))

    private fun performCreate(body: String): ResultActions = mockMvc.perform(
        post("/v1/workspaces/{workspaceId}/guests", DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun createErrorDocument(suffix: String) = document(
        identifier = "createWorkspaceGuest_$suffix",
        resourceDetails = createResource(Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun createResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Workspaces")
        .summary(CREATE_SUMMARY)
        .description(CREATE_DESCRIPTION)
        .requestSchema(Schema("CreateWorkspaceGuestRequest"))
        .responseSchema(responseSchema)

    private fun createRequestField(): FieldDescriptor = fieldWithPath("displayName")
        .description("새 임시 참여자 이름. 앞뒤 공백과 제어문자는 저장 전에 정리된다")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.GUEST_NAME,
            minLength = 1,
            maxLength = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH,
        )

    private fun performRename(body: String): ResultActions = mockMvc.perform(
        patch(
            "/v1/workspaces/{workspaceId}/guests/{guestId}",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.GUEST_ID,
        )
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun renameErrorDocument(suffix: String) = document(
        identifier = "renameWorkspaceGuest_$suffix",
        resourceDetails = renameResource(Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), guestIdParameter()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun renameResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Workspaces")
        .summary(RENAME_SUMMARY)
        .description(RENAME_DESCRIPTION)
        .requestSchema(Schema("RenameWorkspaceGuestRequest"))
        .responseSchema(responseSchema)

    private fun renameRequestField(): FieldDescriptor = fieldWithPath("displayName")
        .description("바꿀 임시 참여자 이름. 앞뒤 공백과 제어문자는 저장 전에 정리된다")
        .docsField(
            JsonFieldType.STRING,
            example = DocsFixtures.GUEST_NAME,
            minLength = 1,
            maxLength = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH,
        )

    private fun performList(
        params: MockHttpServletRequestBuilder.() -> MockHttpServletRequestBuilder = { this },
    ): ResultActions = mockMvc.perform(
        get("/v1/workspaces/{workspaceId}/guests", DocsFixtures.WORKSPACE_ID)
            .params()
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun performDelete(): ResultActions = mockMvc.perform(
        delete(
            "/v1/workspaces/{workspaceId}/guests/{guestId}",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.GUEST_ID,
        )
            .accept(MediaType.APPLICATION_JSON),
    )

    private fun ResultActions.andDocumentListError(code: String, suffix: String): ResultActions =
        andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(
                document(
                    identifier = "getWorkspaceGuests_$suffix",
                    resourceDetails = listResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

    private fun deleteErrorDocument(suffix: String) = document(
        identifier = "deleteWorkspaceGuest_$suffix",
        resourceDetails = deleteResource(Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), guestIdParameter()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun listResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Workspaces")
        .summary(LIST_SUMMARY)
        .description(LIST_DESCRIPTION)
        .responseSchema(responseSchema)

    private fun deleteResource(responseSchema: Schema): ResourceSnippetDetails = resourceDetails()
        .tag("Workspaces")
        .summary(DELETE_SUMMARY)
        .description(DELETE_DESCRIPTION)
        .responseSchema(responseSchema)

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun guestIdParameter() = tsidParameter("guestId", "임시 참여자의 13자리 TSID", DocsFixtures.GUEST_ID)

    private fun pagingParameters(): List<ParameterDescriptor> = listOf(
        parameterWithName("limit")
            .description("한 쪽 크기. 보내지 않으면 쪽으로 끊지 않고 커서 뒤(커서도 없으면 처음부터)의 전건을 돌려준다")
            .docsParameter(optional = true, example = 20, minimum = 1, maximum = 100),
        parameterWithName("afterDisplayName")
            .description("이어 읽기 커서의 이름. 응답의 nextDisplayName 을 그대로 보낸다. afterGuestId 와 함께 보낸다")
            .docsParameter(optional = true, example = DocsFixtures.GUEST_NAME),
        parameterWithName("afterGuestId")
            .description("커서의 짝. 같은 이름 안에서 이 id 보다 큰 것부터. 응답의 nextGuestId 를 그대로 보낸다")
            .docsParameter(optional = true, example = DocsFixtures.GUEST_ID, pattern = DocsFixtures.TSID_PATTERN),
    )

    private fun guestFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.guests")
            .description("임시 참여자 목록. 이름 오름차순이다. 없으면 빈 배열")
            .docsField(JsonFieldType.ARRAY),
        tsidField("data.guests[].guestId", "임시 참여자의 13자리 TSID", DocsFixtures.GUEST_ID),
        fieldWithPath("data.guests[].displayName")
            .description("임시 참여자 이름. 같은 이름이 여럿일 수 있다")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.GUEST_NAME),
        fieldWithPath("data.guests[].noteCount")
            .description("이 임시 참여자가 참여자로 들어가 있는 회의 수. 삭제하면 그만큼의 참여 기록과 화자 연결이 사라진다")
            .docsField(JsonFieldType.NUMBER, example = AFFECTED_NOTE_COUNT, format = "int64", minimum = 0),
        instantField("data.guests[].createdAt", "임시 참여자가 만들어진 시각"),
    )

    @Test
    @WithMockMember
    fun `연동하면 무엇이 바뀌는지 미리 본다`() {
        every {
            previewWorkspaceGuestLinkService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.GUEST_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
        } returns linkResult()

        performLink("link-preview")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.changedNoteCount").value(CHANGED_COUNT))
            // **모든 회의가 합쳐진다** (V41). 건너뛰기가 없어져 임시 참여자도 늘 사라진다
            .andDo(
                document(
                    identifier = "previewWorkspaceGuestLink_Success",
                    resourceDetails = linkResource(PREVIEW_SUMMARY, PREVIEW_DESCRIPTION, Schema("GuestLinkResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), guestIdParameter()),
                        requestFields(targetUserIdField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*linkFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { previewWorkspaceGuestLinkService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `임시 참여자를 계정과 잇는다`() {
        every {
            linkWorkspaceGuestService(
                DocsFixtures.WORKSPACE_ID,
                DocsFixtures.MEMBER_ID,
                DocsFixtures.GUEST_ID,
                DocsFixtures.OTHER_MEMBER_ID,
            )
        } returns linkResult()

        performLink("link")
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.changedNoteCount").value(CHANGED_COUNT))
            .andDo(
                document(
                    identifier = "linkWorkspaceGuest_Success",
                    resourceDetails = linkResource(LINK_SUMMARY, LINK_DESCRIPTION, Schema("GuestLinkResponse")),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), guestIdParameter()),
                        requestFields(targetUserIdField()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*linkFields().toTypedArray())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { linkWorkspaceGuestService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 연동할 수 없다`() {
        every { linkWorkspaceGuestService(any(), any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performLink("link")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(linkErrorDocument("WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `워크스페이스 멤버가 아닌 계정과는 연동할 수 없다`() {
        every { linkWorkspaceGuestService(any(), any(), any(), any()) } throws WorkspaceMemberNotFoundException()

        performLink("link")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(linkErrorDocument("WorkspaceMemberNotFoundException"))
    }

    /** 삭제되었거나 다른 워크스페이스의 임시 참여자다. 화면이 목록을 다시 읽어야 하는 자리다. */
    @Test
    @WithMockMember
    fun `없는 임시 참여자는 연동할 수 없다`() {
        every { linkWorkspaceGuestService(any(), any(), any(), any()) } throws WorkspaceGuestNotFoundException()

        performLink("link")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_GUEST_NOT_FOUND"))
            .andDo(linkErrorDocument("WorkspaceGuestNotFoundException"))
    }

    /**
     * **회의를 잠그는 사이 그 사람이 다른 회의에 추가됐다.** 그 회의는 계획 밖이라 잠기지
     * 않았고, 여기서 더 잠그면 `임시 참여자 → 회의` 순서가 되어 참여자 전체 교체와 엇갈린다.
     * 물러나고 다시 부르게 한다 — **화면은 실패가 아니라 재시도로 다뤄야 하는 자리다.**
     */
    @Test
    @WithMockMember
    fun `연동 중에 회의가 늘면 다시 시도하게 한다`() {
        every { linkWorkspaceGuestService(any(), any(), any(), any()) } throws ConcurrentGuestLinkException()

        performLink("link")
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_GUEST_LINK"))
            .andDo(linkErrorDocument("ConcurrentGuestLinkException"))
    }

    // ── 미리보기의 오류 ──────────────────────────────────────────────────────
    //
    // **실행과 같은 문지기를 지난다.** 미리보기만 통과하고 실행에서 막히면 사람이 확인한 것과
    // 일어나는 일이 어긋나는데, 연동은 되돌릴 수 없어 그 대조가 유일한 사후 확인이다.

    @Test
    @WithMockMember
    fun `ADMIN이 아니면 미리보기도 볼 수 없다`() {
        every { previewWorkspaceGuestLinkService(any(), any(), any(), any()) } throws WorkspaceAccessDeniedException()

        performLink("link-preview")
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_ACCESS_DENIED"))
            .andDo(previewErrorDocument("WorkspaceAccessDeniedException"))
    }

    @Test
    @WithMockMember
    fun `없는 임시 참여자는 미리보기도 못 한다`() {
        every { previewWorkspaceGuestLinkService(any(), any(), any(), any()) } throws WorkspaceGuestNotFoundException()

        performLink("link-preview")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_GUEST_NOT_FOUND"))
            .andDo(previewErrorDocument("WorkspaceGuestNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `워크스페이스 멤버가 아닌 계정은 미리보기도 못 한다`() {
        every {
            previewWorkspaceGuestLinkService(any(), any(), any(), any())
        } throws WorkspaceMemberNotFoundException()

        performLink("link-preview")
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_MEMBER_NOT_FOUND"))
            .andDo(previewErrorDocument("WorkspaceMemberNotFoundException"))
    }

    private fun performLink(path: String): ResultActions = mockMvc.perform(
        post(
            "/v1/workspaces/{workspaceId}/guests/{guestId}/$path",
            DocsFixtures.WORKSPACE_ID,
            DocsFixtures.GUEST_ID,
        )
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content("""{"targetUserId":"${DocsFixtures.OTHER_MEMBER_ID}"}"""),
    )

    private fun previewErrorDocument(suffix: String) = document(
        identifier = "previewWorkspaceGuestLink_$suffix",
        resourceDetails = linkResource(PREVIEW_SUMMARY, PREVIEW_DESCRIPTION, Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), guestIdParameter()),
            requestFields(targetUserIdField()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun linkErrorDocument(suffix: String) = document(
        identifier = "linkWorkspaceGuest_$suffix",
        resourceDetails = linkResource(LINK_SUMMARY, LINK_DESCRIPTION, Schema("AppErrorResponse")),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), guestIdParameter()),
            requestFields(targetUserIdField()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun linkResource(summary: String, description: String, responseSchema: Schema): ResourceSnippetDetails =
        resourceDetails()
            .tag("Workspaces")
            .summary(summary)
            .description(description)
            .requestSchema(Schema("LinkWorkspaceGuestRequest"))
            .responseSchema(responseSchema)

    private fun targetUserIdField(): FieldDescriptor = tsidField(
        "targetUserId",
        "이 임시 참여자를 이을 워크스페이스 멤버의 13자리 TSID",
        DocsFixtures.OTHER_MEMBER_ID,
    )

    /** **모든 회의가 합쳐진다** (V41) - 건너뛰는 회의가 없어 목록도 하나뿐이다. */
    private fun linkResult() = GuestLinkResult(
        changedNoteCount = CHANGED_COUNT,
        changedNotes = listOf(GuestLinkNote(DocsFixtures.NOTE_ID, DocsFixtures.NOTE_TITLE)),
    )

    private fun linkFields(): List<FieldDescriptor> = listOf(
        fieldWithPath("data.changedNoteCount")
            .description("참여 기록의 주인이 그 계정으로 바뀌는(바뀐) 회의 수. **목록이 잘려도 이 값은 안 잘린다**")
            .docsField(JsonFieldType.NUMBER, example = CHANGED_COUNT, format = "int64", minimum = 0),
        fieldWithPath("data.changedNotes")
            .description("바뀌는(바뀐) 회의. 최근순 최대 100건이며 changedNoteCount 와 길이가 다르면 잘린 것이다")
            .docsField(JsonFieldType.ARRAY),
        tsidField("data.changedNotes[].noteId", "회의의 13자리 TSID", DocsFixtures.NOTE_ID),
        fieldWithPath("data.changedNotes[].title")
            .description("회의 제목")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.NOTE_TITLE),
    )
}
