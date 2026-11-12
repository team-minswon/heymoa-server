package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.GetRecordingUsageService
import com.heymoa.billing.application.dto.RecordingUsageResult
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class RecordingUsageControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getRecordingUsageService: GetRecordingUsageService

    @Test
    @WithMockMember
    fun `이번 기간의 녹음 사용량을 조회한다`() {
        every { getRecordingUsageService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns
            RecordingUsageResult(
                workspaceId = DocsFixtures.WORKSPACE_ID,
                enforced = true,
                kind = UsagePeriodKind.FREE,
                period = BillingPeriod(PERIOD_START, PERIOD_END),
                unlimited = false,
                allowanceSamples = ALLOWANCE,
                usedSamples = USED,
                recordingInProgress = true,
                remainingSamples = ALLOWANCE - USED,
            )

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/billing/usage",
                DocsFixtures.WORKSPACE_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.periodKind").value("FREE"))
            .andExpect(jsonPath("$.data.usedMinutes").value(45))
            .andExpect(jsonPath("$.data.remainingMinutes").value(FREE_MINUTES - 45))
            .andExpect(jsonPath("$.data.recordingInProgress").value(true))
            .andDo(
                document(
                    identifier = "getRecordingUsage_Success",
                    resourceDetails = resource().responseSchema(Schema("RecordingUsageResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID)),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.enforced")
                                    .description("사용량 집행 대상인가. false 면 나머지가 모두 null 이다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                fieldWithPath("data.periodKind")
                                    .description("기간의 종류. FREE 는 달력월(Asia/Seoul) 한도, PAID 는 유료 구독 기간(무제한)")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        enumValues = UsagePeriodKind.entries.map { it.name },
                                        example = "FREE",
                                    ),
                                instantField("data.periodStart", "기간 시작(포함)", nullable = true),
                                instantField("data.periodEnd", "기간 끝(제외)", nullable = true),
                                fieldWithPath("data.unlimited")
                                    .description("녹음 무제한인가(유료). true 면 제공량·잔여가 null 이다")
                                    .docsField(JsonFieldType.BOOLEAN, nullable = true, example = false),
                                fieldWithPath("data.sampleRate")
                                    .description("아래 *Samples 의 단위(초당 샘플 수)")
                                    .docsField(JsonFieldType.NUMBER, nullable = true, example = 16_000),
                                samples("allowanceSamples", "이번 기간 제공량. 무제한이면 null", ALLOWANCE),
                                samples("usedSamples", "봉인된 실제 녹음 길이의 합. 제공량을 넘을 수 있다", USED),
                                fieldWithPath("data.recordingInProgress")
                                    .description(
                                        "이 공간에 아직 닫히지 않은 녹음이 있는가. true 면 끝난 뒤 usedSamples 에 반영될 녹음이 있다",
                                    )
                                    .docsField(JsonFieldType.BOOLEAN, nullable = true, example = true),
                                samples(
                                    "remainingSamples",
                                    "새 녹음에 쓸 수 있는 잔여(0 이상). 무제한이면 null",
                                    ALLOWANCE - USED,
                                ),
                                minutes("allowanceMinutes", "제공량의 분 환산(내림, 표시용)", FREE_MINUTES),
                                minutes("usedMinutes", "사용량의 분 환산(내림, 표시용)", 45),
                                minutes("remainingMinutes", "잔여의 분 환산(내림, 표시용)", FREE_MINUTES - 45),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아니면 워크스페이스를 찾을 수 없다`() {
        every {
            getRecordingUsageService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID)
        } throws WorkspaceNotFoundException()

        mockMvc.perform(
            get(
                "/v1/workspaces/{workspaceId}/billing/usage",
                DocsFixtures.WORKSPACE_ID,
            ).accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(
                document(
                    identifier = "getRecordingUsage_WorkspaceNotFoundException",
                    resourceDetails = resource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    private fun samples(name: String, description: String, example: Long) = fieldWithPath("data.$name")
        .description("$description. 단위는 16kHz 샘플")
        .docsField(JsonFieldType.NUMBER, nullable = true, example = example)

    private fun minutes(name: String, description: String, example: Long) = fieldWithPath("data.$name")
        .description(description)
        .docsField(JsonFieldType.NUMBER, nullable = true, example = example)

    private fun resource(): ResourceSnippetDetails = resourceDetails()
        .tag("Billing")
        .summary("녹음 사용량 조회")
        .description(
            "공간의 이번 기간 녹음 사용량을 조회한다. 멤버 누구나 조회한다. 기간은 유효한 유료 구독 기간, 없으면 그 달(Asia/Seoul)의 Free 다. " +
                "새 녹음은 잔여가 0 이면 시작할 때 RECORDING_QUOTA_EXCEEDED(409)로 거절되고, 진행 중인 녹음은 끝까지 기록된다.",
        )

    companion object {
        private const val PER_MINUTE = 16_000L * 60

        /** 설정 기본값을 그대로 쓴다 — Free 한도를 바꾸면 예시도 따라온다. */
        private val FREE_MINUTES = BillingProperties.Free().recordingAllowanceMinutes
        private val ALLOWANCE = FREE_MINUTES * PER_MINUTE
        private const val USED = 45 * PER_MINUTE
        private val PERIOD_START: Instant = Instant.parse("2026-10-31T15:00:00Z")
        private val PERIOD_END: Instant = Instant.parse("2026-11-30T15:00:00Z")
    }
}
