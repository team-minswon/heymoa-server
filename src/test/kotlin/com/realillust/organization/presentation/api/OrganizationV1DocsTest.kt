package com.realillust.organization.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceDocumentation.parameterWithName
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.organization.application.dto.OrganizationDetailResult
import com.realillust.organization.application.dto.OrganizationMemberResult
import com.realillust.organization.application.dto.OrganizationSummaryResult
import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.domain.OrganizationRole
import com.realillust.organization.domain.PlanCode
import com.realillust.support.AbstractDocsTest
import com.realillust.support.dsl.appErrorFields
import com.realillust.support.dsl.appSuccessFields
import com.realillust.support.dsl.arrayField
import com.realillust.support.dsl.numberField
import com.realillust.support.dsl.objectField
import com.realillust.support.dsl.stringField
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class OrganizationV1DocsTest : AbstractDocsTest() {

    @Test
    fun `조직 목록 조회 응답을 문서화한다`() {
        every { getOrganizationsForUserService(any()) } returns listOf(organizationSummary())

        mockMvc.perform(getJson("/v1/organizations").with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-list-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization")
                        .summary("조직 목록 조회")
                        .description("현재 사용자가 속한 조직 목록을 조회합니다.")
                        .responseSchema(Schema("OrganizationListResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                arrayField("data", "조직 목록"),
                                stringField("data[].publicId", "조직 public ID"),
                                stringField("data[].name", "조직 이름"),
                                stringField("data[].role", "사용자의 조직 역할"),
                                stringField("data[].planCode", "조직 plan 코드"),
                                fieldWithPath("data[].memberCount")
                                    .type(JsonFieldType.NULL)
                                    .description("목록 응답에서는 null"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `조직 상세 조회 응답을 문서화한다`() {
        every { getOrganizationDetailService(any(), "org_abc") } returns organizationDetail()

        mockMvc.perform(getJson("/v1/organizations/{publicId}", "org_abc").with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-detail-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization")
                        .summary("조직 상세 조회")
                        .description("조직의 상세 프로필 및 가입 플랜 등의 정보를 조회합니다.")
                        .pathParameters(parameterWithName("publicId").description("조직 public ID"))
                        .responseSchema(Schema("OrganizationResponse"))
                        .responseFields(organizationResponseFields()),
                ),
            )
    }

    @Test
    fun `조직 멤버 목록 조회 응답을 문서화한다`() {
        every { getOrganizationMembersService(any(), "org_abc") } returns listOf(
            OrganizationMemberResult(
                userId = 1L,
                name = "Kim",
                email = "kim@example.com",
                image = null,
                role = OrganizationRole.OWNER,
                joinedAt = Instant.parse("2026-07-02T00:00:00Z"),
            ),
        )

        mockMvc.perform(getJson("/v1/organizations/{publicId}/members", "org_abc").with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-members-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization")
                        .summary("조직 멤버 목록 조회")
                        .description("조직에 소속된 멤버들의 목록과 각각의 역할을 조회합니다.")
                        .pathParameters(parameterWithName("publicId").description("조직 public ID"))
                        .responseSchema(Schema("OrganizationMemberListResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                arrayField("data", "조직 멤버 목록"),
                                numberField("data[].userId", "사용자 ID"),
                                stringField("data[].name", "사용자 이름"),
                                stringField("data[].email", "사용자 이메일"),
                                fieldWithPath("data[].image").type(JsonFieldType.NULL).description("사용자 이미지 URL"),
                                stringField("data[].role", "조직 역할"),
                                stringField("data[].joinedAt", "조직 참여 시각"),
                            ),
                        ),
                ),
            )
    }

    @Test
    fun `조직 이름 수정 응답을 문서화한다`() {
        every {
            updateOrganizationNameService(any(), "org_abc", "RealIllust")
        } returns organizationDetail(name = "RealIllust")

        val body = objectMapper.createObjectNode().put("name", "RealIllust")

        mockMvc.perform(
            patch("/v1/organizations/{publicId}", "org_abc")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body))
                .with(userAuthentication()),
        )
            .andExpect(status().isOk)
            .andDo(
                document(
                    "organization-update-success",
                    ResourceSnippetParameters.builder()
                        .tag("Organization")
                        .summary("조직 이름 수정")
                        .description("조직의 이름을 새로운 값으로 변경합니다.")
                        .pathParameters(parameterWithName("publicId").description("조직 public ID"))
                        .requestSchema(Schema("UpdateOrganizationRequest"))
                        .responseSchema(Schema("OrganizationResponse"))
                        .requestFields(stringField("name", "변경할 조직 이름", maxLength = 255, required = true))
                        .responseFields(organizationResponseFields()),
                ),
            )
    }

    @Test
    fun `조직 권한 없음 응답을 문서화한다`() {
        every { getOrganizationDetailService(any(), "org_other") } throws OrganizationForbiddenException()

        mockMvc.perform(getJson("/v1/organizations/{publicId}", "org_other").with(userAuthentication()))
            .andExpect(status().isForbidden)
            .andDo(
                document(
                    "organization-forbidden",
                    ResourceSnippetParameters.builder()
                        .tag("Organization")
                        .summary("조직 상세 조회")
                        .description("조직의 상세 프로필 및 가입 플랜 등의 정보를 조회합니다.")
                        .pathParameters(parameterWithName("publicId").description("조직 public ID"))
                        .responseSchema(Schema("AppErrorResponse"))
                        .responseFields(appErrorFields(AppErrorType.FORBIDDEN)),
                ),
            )
    }

    private fun organizationResponseFields() = appSuccessFields() + listOf(
        objectField("data", "조직"),
        stringField("data.publicId", "조직 public ID"),
        stringField("data.name", "조직 이름"),
        stringField("data.role", "사용자의 조직 역할"),
        stringField("data.planCode", "조직 plan 코드"),
        numberField("data.memberCount", "조직 멤버 수"),
    )

    private fun organizationSummary(): OrganizationSummaryResult = OrganizationSummaryResult(
        publicId = "org_abc",
        name = "RealIllust",
        role = OrganizationRole.OWNER,
        planCode = PlanCode.FREE,
    )

    private fun organizationDetail(name: String = "RealIllust"): OrganizationDetailResult = OrganizationDetailResult(
        publicId = "org_abc",
        name = name,
        role = OrganizationRole.OWNER,
        planCode = PlanCode.FREE,
        memberCount = 1,
    )
}
