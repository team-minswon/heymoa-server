package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.ListAdminWorkspaceUsageService
import com.heymoa.billing.application.dto.AdminWorkspaceUsageItem
import com.heymoa.billing.application.dto.AdminWorkspaceUsagePage
import com.heymoa.billing.application.dto.RecordingUsageResult
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.user.application.OperatorAccessHandler
import com.heymoa.workspace.application.dto.AdminWorkspaceMemberProjection
import com.heymoa.workspace.application.dto.AdminWorkspaceProjection
import com.heymoa.workspace.domain.WorkspaceMemberRole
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
import java.time.Instant

class AdminWorkspaceUsageControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var listAdminWorkspaceUsage: ListAdminWorkspaceUsageService

    @Autowired private lateinit var operators: OperatorAccessHandler

    private val item = AdminWorkspaceUsageItem(
        workspace = AdminWorkspaceProjection(
            workspaceId = DocsFixtures.WORKSPACE_ID,
            name = DocsFixtures.WORKSPACE_NAME,
            createdAt = DocsFixtures.OCCURRED_AT,
        ),
        usage = RecordingUsageResult(
            workspaceId = DocsFixtures.WORKSPACE_ID,
            enforced = true,
            kind = UsagePeriodKind.FREE,
            period = BillingPeriod(PERIOD_START, PERIOD_END),
            unlimited = false,
            allowanceSamples = ALLOWANCE,
            usedSamples = USED,
            recordingInProgress = true,
            remainingSamples = ALLOWANCE - USED,
        ),
        members = listOf(
            AdminWorkspaceMemberProjection(
                workspaceId = DocsFixtures.WORKSPACE_ID,
                userId = DocsFixtures.OTHER_MEMBER_ID,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                role = WorkspaceMemberRole.ADMIN,
                joinedAt = DocsFixtures.OCCURRED_AT,
            ),
        ),
    )

    @Test
    @WithMockMember
    fun `운영자가 워크스페이스별 녹음 사용량과 참여자를 조회한다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        every {
            listAdminWorkspaceUsage(DocsFixtures.MEMBER_ID, DocsFixtures.OCCURRED_AT, DocsFixtures.WORKSPACE_ID, 100)
        } returns AdminWorkspaceUsagePage(listOf(item), hasMore = true)

        mockMvc.perform(
            get("/v1/admin/workspaces/usage")
                .param("afterCreatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterId", DocsFixtures.WORKSPACE_ID)
                .param("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.workspaces[0].workspaceId").value(DocsFixtures.WORKSPACE_ID))
            .andExpect(jsonPath("$.data.workspaces[0].usage.usedMinutes").value(45))
            .andExpect(jsonPath("$.data.workspaces[0].members[0].role").value("ADMIN"))
            .andExpect(jsonPath("$.data.nextId").value(DocsFixtures.WORKSPACE_ID))
            .andDo(
                document(
                    identifier = "listAdminWorkspaceUsage_Success",
                    resourceDetails = resource("AdminWorkspaceUsageListResponse"),
                    snippets = arrayOf(
                        queryParameters(*parameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.workspaces")
                                    .description("워크스페이스 목록. 생성 최신순 한 쪽. 삭제 중인 워크스페이스는 없다")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.workspaces[].workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
                                fieldWithPath("data.workspaces[].name").description("워크스페이스 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.WORKSPACE_NAME),
                                instantField("data.workspaces[].createdAt", "워크스페이스 생성 시각"),
                                fieldWithPath("data.workspaces[].usage")
                                    .description(
                                        "이번 기간 녹음 사용량. GET /v1/workspaces/{workspaceId}/billing/usage 와 같은 계산·같은 모양이다",
                                    )
                                    .docsField(JsonFieldType.OBJECT),
                                fieldWithPath("data.workspaces[].usage.enforced")
                                    .description("사용량 집행 대상인가. false 면 나머지가 모두 null 이다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.workspaces[].usage.periodKind")
                                    .description("기간의 종류. FREE 는 달력월(Asia/Seoul) 한도, PAID 는 유료 구독 기간(무제한)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        enumValues = UsagePeriodKind.entries.map { it.name },
                                        example = "FREE",
                                    ),
                                instantField("data.workspaces[].usage.periodStart", "기간 시작(포함)", nullable = true),
                                instantField("data.workspaces[].usage.periodEnd", "기간 끝(제외)", nullable = true),
                                fieldWithPath("data.workspaces[].usage.unlimited")
                                    .description("녹음 무제한인가(유료). true 면 제공량·잔여가 null 이다")
                                    .docsField(JsonFieldType.BOOLEAN, nullable = true, example = false),
                                fieldWithPath("data.workspaces[].usage.sampleRate")
                                    .description("아래 *Samples 의 단위(초당 샘플 수)")
                                    .docsField(JsonFieldType.NUMBER, nullable = true, example = 16_000),
                                samples("allowanceSamples", "이번 기간 제공량. 무제한이면 null", ALLOWANCE),
                                samples("usedSamples", "봉인된 실제 녹음 길이의 합. 제공량을 넘을 수 있다", USED),
                                fieldWithPath("data.workspaces[].usage.recordingInProgress")
                                    .description("이 워크스페이스에 아직 닫히지 않은 녹음이 있는가")
                                    .docsField(JsonFieldType.BOOLEAN, nullable = true, example = true),
                                samples("remainingSamples", "새 녹음에 쓸 수 있는 잔여(0 이상). 무제한이면 null", ALLOWANCE - USED),
                                minutes("allowanceMinutes", "제공량의 분 환산(내림, 표시용)", FREE_MINUTES),
                                minutes("usedMinutes", "사용량의 분 환산(내림, 표시용)", 45),
                                minutes("remainingMinutes", "잔여의 분 환산(내림, 표시용)", FREE_MINUTES - 45),
                                fieldWithPath("data.workspaces[].members")
                                    .description("참여자 목록. 참여 순. 탈퇴한 사용자는 없다")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField(
                                    "data.workspaces[].members[].userId",
                                    "사용자 식별자",
                                    DocsFixtures.OTHER_MEMBER_ID,
                                ),
                                fieldWithPath("data.workspaces[].members[].name").description("이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.workspaces[].members[].email").description("가입 이메일")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_EMAIL),
                                fieldWithPath("data.workspaces[].members[].role").description("워크스페이스 안의 역할")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        enumValues = WorkspaceMemberRole.entries.map { it.name },
                                        example = "ADMIN",
                                    ),
                                instantField("data.workspaces[].members[].joinedAt", "워크스페이스 참여 시각"),
                                fieldWithPath("data.hasMore").description("다음 쪽이 있는가")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                instantField(
                                    "data.nextCreatedAt",
                                    "다음 쪽 커서(afterCreatedAt). 다음 쪽이 없으면 null",
                                    nullable = true,
                                ),
                                tsidField(
                                    "data.nextId",
                                    "다음 쪽 커서(afterId). 다음 쪽이 없으면 null",
                                    DocsFixtures.WORKSPACE_ID,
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

        mockMvc.perform(get("/v1/admin/workspaces/usage").param("limit", "501").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(documentError("listAdminWorkspaceUsage_BadRequest"))

        verify(exactly = 0) { listAdminWorkspaceUsage(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 서비스를 부르지 않고 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        mockMvc.perform(get("/v1/admin/workspaces/usage").param("limit", "501").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(documentError("listAdminWorkspaceUsage_NoResourceFoundException"))

        verify(exactly = 0) { listAdminWorkspaceUsage(any(), any(), any(), any()) }
    }

    private fun samples(name: String, description: String, example: Long) =
        fieldWithPath("data.workspaces[].usage.$name")
            .description("$description. 단위는 16kHz 샘플")
            .docsField(JsonFieldType.NUMBER, nullable = true, example = example)

    private fun minutes(name: String, description: String, example: Long) =
        fieldWithPath("data.workspaces[].usage.$name")
            .description(description)
            .docsField(JsonFieldType.NUMBER, nullable = true, example = example)

    private fun resource(responseSchema: String) = resourceDetails().tag("Admin").summary("워크스페이스별 녹음 사용량과 참여자(운영자)")
        .description(DESCRIPTION)
        .responseSchema(Schema(responseSchema))

    private fun parameters() = arrayOf(
        parameterWithName("afterCreatedAt")
            .description("이 생성 시각보다 **먼저** 만들어진 워크스페이스부터. afterId 와 함께 보낸다")
            .docsParameter(optional = true, format = "date-time"),
        parameterWithName("afterId")
            .description("커서의 짝. 같은 생성 시각 안에서 이 id 보다 작은 것부터")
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
            "삭제 중이 아닌 워크스페이스를 생성 최신순으로 주고, 각 워크스페이스의 이번 기간 녹음 사용량과 참여자를 함께 준다. " +
                "usage 는 멤버 화면의 GET /v1/workspaces/{workspaceId}/billing/usage 와 같은 계산이다. " +
                "로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 이 서버에 없는 경로와 같은 404(NOT_FOUND)다."

        const val PER_MINUTE = 16_000L * 60
        val FREE_MINUTES = BillingProperties.Free().recordingAllowanceMinutes
        val ALLOWANCE = FREE_MINUTES * PER_MINUTE
        const val USED = 45 * PER_MINUTE
        val PERIOD_START: Instant = Instant.parse("2026-10-31T15:00:00Z")
        val PERIOD_END: Instant = Instant.parse("2026-11-30T15:00:00Z")
    }
}
