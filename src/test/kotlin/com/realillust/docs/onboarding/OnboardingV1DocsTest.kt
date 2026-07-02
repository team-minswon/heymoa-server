package com.realillust.docs.onboarding

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.booleanField
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class OnboardingV1DocsTest : AbstractDocsTest() {

    @Test
    fun `온보딩 프로필 제출 응답을 문서화한다`() {
        every { submitOnboardingProfileService(any()) } returns OnboardingCompletionResult(onboardingCompleted = true)

        val body = objectMapper.createObjectNode()
            .put("acquisitionSource", "search")
            .put("userType", "developer")
            .put("primaryUseCase", "ai-image-detection")

        mockMvc.perform(postJson("/v1/onboarding/profile", body).with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "onboarding-profile-submit-success",
                    ResourceSnippetParameters.builder()
                        .tag("Onboarding")
                        .summary("온보딩 프로필 제출")
                        .description("사용자 온보딩 프로필을 제출하고 온보딩 완료 상태로 전환합니다.")
                        .requestSchema(Schema("SubmitOnboardingProfileRequest"))
                        .responseSchema(Schema("OnboardingCompletionResponse"))
                        .requestFields(
                            stringField("acquisitionSource", "유입 경로"),
                            stringField("userType", "사용자 유형"),
                            stringField("primaryUseCase", "주요 사용 목적"),
                        )
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "온보딩 완료 결과"),
                                booleanField("data.onboardingCompleted", "온보딩 완료 여부"),
                            ),
                        ),
                ),
            )
    }
}
