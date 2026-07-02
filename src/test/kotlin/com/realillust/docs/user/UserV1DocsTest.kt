package com.realillust.docs.user

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.ResourceSnippetParameters
import com.epages.restdocs.apispec.Schema
import com.realillust.docs.support.AbstractDocsTest
import com.realillust.docs.support.dsl.appSuccessFields
import com.realillust.docs.support.dsl.booleanField
import com.realillust.docs.support.dsl.numberField
import com.realillust.docs.support.dsl.objectField
import com.realillust.docs.support.dsl.stringField
import com.realillust.user.application.dto.UserMeResult
import io.mockk.every
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class UserV1DocsTest : AbstractDocsTest() {

    @Test
    fun `현재 사용자 조회 응답을 문서화한다`() {
        every { getCurrentUserService(any()) } returns UserMeResult(
            id = 1L,
            email = "kim@example.com",
            name = "Kim",
            image = "https://example.com/me.png",
            onboardingCompleted = true,
        )

        mockMvc.perform(getJson("/v1/users/me").with(userAuthentication()))
            .andExpect(status().isOk)
            .andDo(
                document(
                    "user-me-success",
                    ResourceSnippetParameters.builder()
                        .tag("User")
                        .summary("현재 사용자 조회")
                        .description("현재 인증된 사용자의 프로필과 온보딩 상태를 조회합니다.")
                        .responseSchema(Schema("UserMeResponse"))
                        .responseFields(
                            appSuccessFields() + listOf(
                                objectField("data", "현재 사용자"),
                                numberField("data.id", "사용자 ID"),
                                stringField("data.email", "사용자 이메일"),
                                stringField("data.name", "사용자 이름"),
                                stringField("data.image", "사용자 이미지 URL"),
                                booleanField("data.onboardingCompleted", "온보딩 완료 여부"),
                            ),
                        ),
                ),
            )
    }
}
