package com.realillust.docs.analysis

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.analysis.application.dto.AnalysisListItemResult
import com.realillust.analysis.application.dto.UsageSummaryResult
import com.realillust.analysis.domain.AnalysisSource
import com.realillust.analysis.domain.AnalysisStatus
import com.realillust.common.application.pagination.PageResult
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.arrayField
import com.realillust.docs.support.dsl.booleanField
import com.realillust.docs.support.dsl.numberField
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant
import java.util.*

class OrganizationAnalysisV1DocsTest : AbstractDocsTest() {

    @Test
    fun `조직 analysis 목록 조회 응답을 문서화한다`() {
        every {
            getAnalysesForOrganizationService(
                any(),
                "org_abc",
                any(),
                null,
                50,
            )
        } returns PageResult(items = listOf(analysisItem()), hasNext = false, lastCursor = null)

        mockMvc.perform(
            getJson("/v1/organizations/{organizationPublicId}/analyses", "org_abc").with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-analysis-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization Analysis")
                        .summary("조직 analysis 목록 조회")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .queryParameters(
                            parameterWithName("limit").description("조회 개수").optional(),
                            parameterWithName("cursor").description("다음 페이지 cursor").optional(),
                            parameterWithName("status").description("analysis 상태 필터").optional(),
                            parameterWithName("source").description("analysis source 필터").optional(),
                        )
                        .responseSchema(Schema("AnalysisPageResponse"))
                        .responseFields(
                            appSuccessFields() + pageFields("data") + listOf(
                                arrayField("data.items", "analysis 목록"),
                                stringField("data.items[].analysisId", "analysis ID"),
                                stringField("data.items[].status", "analysis 상태"),
                                stringField("data.items[].source", "analysis source"),
                                numberField("data.items[].apiKeyId", "요청에 사용된 API key ID"),
                                stringField("data.items[].createdAt", "생성 시각"),
                                stringField("data.items[].updatedAt", "수정 시각"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `조직 현재 사용량 조회 응답을 문서화한다`() {
        every { getUsageSummaryService(any(), "org_abc") } returns UsageSummaryResult(
            periodStart = Instant.parse("2026-07-01T00:00:00Z"),
            periodEnd = Instant.parse("2026-08-01T00:00:00Z"),
            limitCount = 100,
            usedCount = 12,
            reservedCount = 3,
        )

        mockMvc.perform(
            getJson("/v1/organizations/{organizationPublicId}/usage/current", "org_abc").with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-usage-current-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization Usage")
                        .summary("조직 현재 사용량 조회")
                        .pathParameters(parameterWithName("organizationPublicId").description("조직 public ID"))
                        .responseSchema(Schema("UsageSummaryResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "현재 월간 사용량"),
                                stringField("data.periodStart", "사용량 기간 시작"),
                                stringField("data.periodEnd", "사용량 기간 종료"),
                                numberField("data.limitCount", "월간 한도"),
                                numberField("data.usedCount", "확정 사용량"),
                                numberField("data.reservedCount", "예약 사용량"),
                                numberField("data.remainingCount", "남은 사용량"),
                            ),
                        ),
                ),
            )
    }

    private fun pageFields(prefix: String) = listOf(
        objectField(prefix, "페이지 응답"),
        booleanField("$prefix.hasNext", "다음 페이지 존재 여부"),
        numberField("$prefix.size", "현재 페이지 item 수"),
        org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath("$prefix.lastCursor")
            .type(org.springframework.restdocs.payload.JsonFieldType.NULL)
            .description("다음 페이지 cursor. 다음 페이지가 없으면 null"),
    )

    private fun analysisItem(): AnalysisListItemResult = AnalysisListItemResult(
        cursorId = 10L,
        analysisId = UUID.fromString("0197be67-89ab-7cde-b012-3456789abcde"),
        status = AnalysisStatus.SUCCEEDED,
        source = AnalysisSource.API,
        apiKeyId = 1L,
        createdAt = Instant.parse("2026-07-02T00:00:00Z"),
        updatedAt = Instant.parse("2026-07-02T00:01:00Z"),
    )
}
