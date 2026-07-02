package com.realillust.onboarding.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.onboarding.application.dto.OnboardingCompletionResult
import com.realillust.support.AbstractDocsTest
import com.realillust.support.dsl.appSuccessFields
import com.realillust.support.dsl.booleanField
import com.realillust.support.dsl.objectField
import com.realillust.support.dsl.stringField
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
                            stringField("acquisitionSource", "유입 경로", maxLength = 80, required = true),
                            stringField("userType", "사용자 유형", maxLength = 80, required = true),
                            stringField("primaryUseCase", "주요 사용 목적", maxLength = 80, required = true),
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
