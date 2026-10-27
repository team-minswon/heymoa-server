package com.heymoa.agentdelegation.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.agentdelegation.application.GetAgentDelegationUsagesService
import com.heymoa.agentdelegation.application.GetAgentDelegationsService
import com.heymoa.agentdelegation.application.RevokeAgentDelegationService
import com.heymoa.agentdelegation.application.dto.AgentDelegationResult
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsageProjection
import com.heymoa.agentdelegation.application.dto.AgentDelegationUsagesResult
import com.heymoa.agentdelegation.application.dto.CreatedAgentDelegationResult
import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class AgentDelegationControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var createAgentDelegationService: CreateAgentDelegationService

    @Autowired
    private lateinit var getAgentDelegationsService: GetAgentDelegationsService

    @Autowired
    private lateinit var revokeAgentDelegationService: RevokeAgentDelegationService

    @Autowired
    private lateinit var getAgentDelegationUsagesService: GetAgentDelegationUsagesService

    @Test
    @WithMockMember
    fun `외부 에이전트 연결을 만들면 토큰 원문을 한 번만 돌려준다`() {
        every {
            createAgentDelegationService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, CONNECTION_NAME, true)
        } returns CreatedAgentDelegationResult(delegationResult(), TOKEN)

        performCreate(CONNECTION_NAME, allowTaskChanges = true)
            .andExpect(status().isCreated)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.token").value(TOKEN))
            .andExpect(jsonPath("$.data.delegation.status").value("ACTIVE"))
            .andDo(
                document(
                    identifier = "createAgentDelegation_Success",
                    resourceDetails = createResource(Schema("CreatedAgentDelegationResponse")),
                    snippets = arrayOf(
                        requestFields(createRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.delegation").description("만든 연결").docsField(JsonFieldType.OBJECT),
                                *delegationFields("data.delegation.", unused = true).toTypedArray(),
                                fieldWithPath("data.token")
                                    .description("외부 에이전트에 넣을 개인 토큰. **이 응답에서만 나간다** — 다시 볼 수 없다")
                                    .docsField(JsonFieldType.STRING, example = TOKEN),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) {
            createAgentDelegationService(DocsFixtures.MEMBER_ID, DocsFixtures.WORKSPACE_ID, CONNECTION_NAME, true)
        }
    }

    @Test
    @WithMockMember
    fun `연결 이름이 비어 있으면 잘못된 요청을 응답한다`() {
        performCreate(" ")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "createAgentDelegation_BadRequest",
                    resourceDetails = createResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(createRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { createAgentDelegationService(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 워크스페이스로 연결을 만들면 워크스페이스를 찾을 수 없다고 응답한다`() {
        every { createAgentDelegationService(any(), any(), any(), any()) } throws WorkspaceNotFoundException()

        performCreate(CONNECTION_NAME)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "createAgentDelegation_WorkspaceNotFoundException",
                    resourceDetails = createResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(createRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `외부 에이전트가 꺼진 워크스페이스로 연결을 만들면 막혀 있다고 응답한다`() {
        every { createAgentDelegationService(any(), any(), any(), any()) } throws AgentAccessDisabledException()

        performCreate(CONNECTION_NAME)
            .andExpect(status().isForbidden)
            .andExpect(jsonPath("$.error.code").value("AGENT_ACCESS_DISABLED"))
            .andDo(
                document(
                    identifier = "createAgentDelegation_AgentAccessDisabledException",
                    resourceDetails = createResource(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        requestFields(createRequestFields()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `내 외부 에이전트 연결 목록을 조회한다`() {
        val revoked = delegationResult().copy(
            status = AgentDelegationStatus.REVOKED,
            lastUsedAt = LAST_USED_AT,
            expiresAt = LAST_USED_AT.plus(AgentDelegation.IDLE_EXPIRY),
            revokedAt = REVOKED_AT,
            revokeReason = AgentDelegationRevokeReason.USER,
        )
        every { getAgentDelegationsService(DocsFixtures.MEMBER_ID) } returns listOf(revoked)

        mockMvc.perform(get("/v1/agent-delegations").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.delegations[0].delegationId").value(DELEGATION_ID))
            .andExpect(jsonPath("$.data.delegations[0].token").doesNotExist())
            .andDo(
                document(
                    identifier = "getAgentDelegations_Success",
                    resourceDetails = resourceDetails()
                        .tag(TAG)
                        .summary("내 외부 에이전트 연결 목록")
                        .description(
                            "내가 맡긴 연결을 워크스페이스와 상관없이 최근 것부터 돌려준다. 회수·만료된 연결도 남는다. " +
                                "토큰 원문은 나가지 않고 앞자리만 나간다.",
                        )
                        .responseSchema(Schema("AgentDelegationsResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.delegations").description("내 연결 목록").docsField(JsonFieldType.ARRAY),
                                *delegationFields("data.delegations[].", unused = false).toTypedArray(),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `외부 에이전트 연결을 회수한다`() {
        every { revokeAgentDelegationService(DocsFixtures.MEMBER_ID, DELEGATION_ID) } returns Unit

        mockMvc.perform(delete("/v1/agent-delegations/{delegationId}", DELEGATION_ID))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "revokeAgentDelegation_Success",
                    resourceDetails = revokeResource(),
                    snippets = arrayOf(pathParameters(delegationIdParameter())),
                ),
            )

        verify(exactly = 1) { revokeAgentDelegationService(DocsFixtures.MEMBER_ID, DELEGATION_ID) }
    }

    @Test
    @WithMockMember
    fun `없거나 남의 연결을 회수하면 찾을 수 없다고 응답한다`() {
        every { revokeAgentDelegationService(any(), any()) } throws AgentDelegationNotFoundException()

        mockMvc.perform(delete("/v1/agent-delegations/{delegationId}", DELEGATION_ID))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_DELEGATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "revokeAgentDelegation_AgentDelegationNotFoundException",
                    resourceDetails = revokeResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(delegationIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `내 외부 에이전트 연결의 사용 내역을 최근 것부터 조회한다`() {
        every {
            getAgentDelegationUsagesService(DocsFixtures.MEMBER_ID, DELEGATION_ID, LAST_USED_AT, USAGE_ID)
        } returns AgentDelegationUsagesResult(
            listOf(
                AgentDelegationUsageProjection(
                    usageId = OLDER_USAGE_ID,
                    toolName = "list_project_items",
                    outcome = AgentDelegationUsageOutcome.SUCCEEDED,
                    resultCount = 12,
                    occurredAt = LAST_USED_AT.minusSeconds(30),
                ),
            ),
            hasMore = true,
        )

        mockMvc.perform(
            get("/v1/agent-delegations/{delegationId}/usages", DELEGATION_ID)
                .param("afterOccurredAt", LAST_USED_AT.toString())
                .param("afterUsageId", USAGE_ID)
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.usages[0].toolName").value("list_project_items"))
            .andExpect(jsonPath("$.data.nextUsageId").value(OLDER_USAGE_ID))
            .andDo(
                document(
                    identifier = "getAgentDelegationUsages_Success",
                    resourceDetails = usagesResource().responseSchema(Schema("AgentDelegationUsagesResponse")),
                    snippets = arrayOf(
                        pathParameters(usagesDelegationIdParameter()),
                        queryParameters(
                            parameterWithName("afterOccurredAt")
                                .description("이 시각보다 **오래된** 것부터. 직전 응답의 `nextOccurredAt` 을 그대로 싣는다")
                                .docsParameter(
                                    optional = true,
                                    format = "date-time",
                                    example = LAST_USED_AT.toString(),
                                ),
                            parameterWithName("afterUsageId")
                                .description("커서의 짝. 직전 응답의 `nextUsageId`. 같은 시각 안에서 이 id 보다 작은 것부터")
                                .docsParameter(
                                    optional = true,
                                    example = USAGE_ID,
                                    pattern = DocsFixtures.TSID_PATTERN,
                                ),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.usages")
                                    .description("도구 호출 내역. 최근 것부터 한 쪽 최대 20개")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.usages[].usageId", "내역 한 줄의 13자리 TSID", OLDER_USAGE_ID),
                                fieldWithPath("data.usages[].toolName")
                                    .description("에이전트가 부른 MCP 도구 이름")
                                    .docsField(JsonFieldType.STRING, example = "list_project_items"),
                                fieldWithPath("data.usages[].outcome")
                                    .description("SUCCEEDED 는 결과를 돌려줌, FAILED 는 도구가 오류로 끝남")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = AgentDelegationUsageOutcome.entries.map { it.name },
                                        example = AgentDelegationUsageOutcome.SUCCEEDED.name,
                                    ),
                                fieldWithPath("data.usages[].resultCount")
                                    .description("돌려준 결과 건수. 건수로 셀 수 없는 도구나 실패면 null")
                                    .docsField(JsonFieldType.NUMBER, nullable = true, example = 12, format = "int32"),
                                instantField("data.usages[].occurredAt", "요청 시각"),
                                fieldWithPath("data.hasMore")
                                    .description("커서 뒤에 더 있나. 총 개수를 세지 않고 한 건 더 읽어 정한다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.nextOccurredAt")
                                    .description("다음 요청에 그대로 실을 커서. 더 없으면 null")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        format = "date-time",
                                        example = LAST_USED_AT.minusSeconds(30).toString(),
                                    ),
                                tsidField(
                                    "data.nextUsageId",
                                    "커서의 짝. 시각만으로는 같은 시각의 내역이 빠진다. 더 없으면 null",
                                    OLDER_USAGE_ID,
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
    fun `없거나 남의 연결의 사용 내역은 찾을 수 없다고 응답한다`() {
        every { getAgentDelegationUsagesService(any(), any(), any(), any()) } throws AgentDelegationNotFoundException()

        mockMvc.perform(get("/v1/agent-delegations/{delegationId}/usages", DELEGATION_ID))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("AGENT_DELEGATION_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getAgentDelegationUsages_AgentDelegationNotFoundException",
                    resourceDetails = usagesResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        pathParameters(usagesDelegationIdParameter()),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    private fun usagesResource() = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결의 사용 내역")
        .description(
            "내 연결로 에이전트가 부른 도구를 최근 것부터 돌려준다. 도구 인자·결과 본문은 남기지 않아 나가지 않는다. " +
                "회수·만료된 연결도 볼 수 있다. 남의 연결은 같은 워크스페이스의 관리자에게도 없는 것과 같다. " +
                "커서는 (occurredAt, usageId) 복합이고 둘을 함께 보낸다.",
        )

    private fun usagesDelegationIdParameter() = tsidParameter("delegationId", "내역을 볼 연결의 13자리 TSID", DELEGATION_ID)

    private fun performCreate(name: String, allowTaskChanges: Boolean? = null) = mockMvc.perform(
        post("/v1/agent-delegations")
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(
                objectMapper.writeValueAsString(
                    mapOf(
                        "workspaceId" to DocsFixtures.WORKSPACE_ID,
                        "name" to name,
                        "allowTaskChanges" to allowTaskChanges,
                    )
                        .filterValues { it != null },
                ),
            ),
    )

    private fun createResource(responseSchema: Schema) = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결 만들기")
        .description(
            "워크스페이스 하나를 외부 에이전트에 맡기고 개인 토큰을 발급한다. 맡긴 사람이 그 워크스페이스의 멤버여야 한다. " +
                "토큰 원문은 이 응답에서만 나간다. 마지막 사용 뒤 90일 동안 쓰지 않으면 만료된다.",
        )
        .requestSchema(Schema("CreateAgentDelegationRequest"))
        .responseSchema(responseSchema)

    private fun revokeResource() = resourceDetails()
        .tag(TAG)
        .summary("외부 에이전트 연결 회수")
        .description("내 연결을 끊는다. 이미 회수한 연결을 다시 회수해도 성공한다. 남의 연결은 없는 것과 같다.")

    private fun createRequestFields(): List<FieldDescriptor> = listOf(
        tsidField("workspaceId", "맡길 워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("name")
            .description("연결을 알아볼 이름. 화면의 「연결한 에이전트」로 보인다")
            .docsField(
                JsonFieldType.STRING,
                example = CONNECTION_NAME,
                minLength = 1,
                maxLength = AgentDelegation.MAX_NAME_LENGTH,
            ),
        fieldWithPath("allowTaskChanges")
            .description("에이전트가 내 이름으로 할 일을 만들고 고쳐도 되는가. 안 보내면 거짓이고, 만든 뒤에는 바꿀 수 없다")
            .docsField(JsonFieldType.BOOLEAN, optional = true, example = true),
    )

    /**
     * [unused] 면 쓴 적도 회수된 적도 없는 막 만든 연결이라 세 필드가 null 이다. 값이 null 인 필드는 restdocs 가
     * 타입을 NULL 로 보므로 그때만 NULL 로 적고 형식·예시를 실어 계약은 nullable 문자열로 남긴다
     * (선례: `TranscriptionSessionControllerDocsTest`).
     */
    private fun delegationFields(prefix: String, unused: Boolean): List<FieldDescriptor> = listOf(
        tsidField("${prefix}delegationId", "연결의 13자리 TSID", DELEGATION_ID),
        fieldWithPath("${prefix}name").description("연결 이름").docsField(JsonFieldType.STRING, example = CONNECTION_NAME),
        tsidField("${prefix}workspaceId", "맡긴 워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("${prefix}workspaceName")
            .description("맡긴 워크스페이스 이름")
            .docsField(JsonFieldType.STRING, example = DocsFixtures.WORKSPACE_NAME),
        fieldWithPath("${prefix}credentialKind")
            .description("연결 자격 종류. 개인 토큰으로 만든 연결과 OAuth 동의로 만든 연결이 있다")
            .docsField(
                JsonFieldType.STRING,
                enumValues = AgentCredentialKind.entries.map { it.name },
                example = AgentCredentialKind.PERSONAL_TOKEN.name,
            ),
        fieldWithPath("${prefix}allowTaskChanges")
            .description("에이전트가 할 일을 만들고 고쳐도 되는가. 연결할 때 정하고 바뀌지 않는다")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("${prefix}tokenHint")
            .description("개인 토큰 앞자리. 어느 토큰인지 알아보는 용도이고 원문을 다시 만들 수 없다. OAuth 연결은 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = TOKEN_HINT),
        fieldWithPath("${prefix}status")
            .description("조회 시각 기준 상태. 회수가 만료보다 앞선다")
            .docsField(
                JsonFieldType.STRING,
                enumValues = AgentDelegationStatus.entries.map { it.name },
                example = AgentDelegationStatus.ACTIVE.name,
            ),
        instantField("${prefix}createdAt", "연결을 만든 시각"),
        nullableField(
            "${prefix}lastUsedAt",
            "마지막으로 쓴 시각. 한 시간 단위로만 갱신된다. 쓴 적이 없으면 null",
            isNull = unused,
            format = "date-time",
            example = LAST_USED_AT.toString(),
        ),
        instantField("${prefix}expiresAt", "이 시각부터 만료다. 쓸 때마다 90일 뒤로 밀린다"),
        nullableField(
            "${prefix}revokedAt",
            "회수된 시각. 회수되지 않았으면 null",
            isNull = unused,
            format = "date-time",
            example = REVOKED_AT.toString(),
        ),
        nullableField(
            "${prefix}revokeReason",
            "회수 사유 — USER 는 본인 회수, MEMBERSHIP_ENDED 는 워크스페이스를 떠남, REFRESH_TOKEN_REUSED 는 " +
                "OAuth 연결의 바뀐 refresh 토큰이 다시 쓰임, AGENT_ACCESS_DISABLED 는 워크스페이스 ADMIN 이 외부 에이전트 " +
                "연결을 끔, ADMIN 은 워크스페이스 ADMIN 이 이 연결을 끊음. 회수되지 않았으면 null",
            isNull = unused,
            enumValues = AgentDelegationRevokeReason.entries.map { it.name },
            example = AgentDelegationRevokeReason.USER.name,
        ),
    )

    private fun nullableField(
        path: String,
        description: String,
        isNull: Boolean,
        format: String? = null,
        enumValues: List<String> = emptyList(),
        example: String,
    ): FieldDescriptor = fieldWithPath(path)
        .description(description)
        .docsField(
            if (isNull) JsonFieldType.NULL else JsonFieldType.STRING,
            nullable = true,
            format = format,
            enumValues = enumValues,
            example = example,
        )

    private fun delegationIdParameter() = tsidParameter("delegationId", "회수할 연결의 13자리 TSID", DELEGATION_ID)

    private fun delegationResult() = AgentDelegationResult(
        delegationId = DELEGATION_ID,
        name = CONNECTION_NAME,
        workspaceId = DocsFixtures.WORKSPACE_ID,
        workspaceName = DocsFixtures.WORKSPACE_NAME,
        credentialKind = AgentCredentialKind.PERSONAL_TOKEN,
        allowsTaskChanges = true,
        tokenHint = TOKEN_HINT,
        status = AgentDelegationStatus.ACTIVE,
        createdAt = CREATED_AT,
        lastUsedAt = null,
        expiresAt = CREATED_AT.plus(AgentDelegation.IDLE_EXPIRY),
        revokedAt = null,
        revokeReason = null,
    )

    companion object {
        private const val TAG = "AgentDelegation"
        private const val DELEGATION_ID = "0HZX2K7M9Q4BD"
        private const val USAGE_ID = "0HZX2K7M9Q4BF"
        private const val OLDER_USAGE_ID = "0HZX2K7M9Q4BE"
        private const val CONNECTION_NAME = "노트북 Claude Code"
        private const val TOKEN = "hm_4f9Qz8LmT2vXc7Rb1NkYp0Hs6JdWe3UaGi5OtCyB2"
        private const val TOKEN_HINT = "hm_4f9Qz8L"
        private val CREATED_AT: Instant = Instant.parse("2026-10-01T09:00:00Z")
        private val LAST_USED_AT: Instant = Instant.parse("2026-10-01T12:00:00Z")
        private val REVOKED_AT: Instant = Instant.parse("2026-10-02T09:00:00Z")
    }
}
