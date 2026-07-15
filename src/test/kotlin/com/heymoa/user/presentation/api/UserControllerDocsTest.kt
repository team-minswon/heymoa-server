package com.heymoa.user.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.application.exception.UserNotFoundException
import com.ninjasquad.springmockk.MockkBean
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

@WebMvcTest(UserController::class)
class UserControllerDocsTest : AbstractDocsTest() {
    @MockkBean
    private lateinit var getCurrentUserInfoService: GetCurrentUserInfoService

    @Test
    @WithMockMember
    fun `현재 인증된 사용자 정보를 조회한다`() {
        every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } returns CurrentUserInfoProjection(
            userId = DocsFixtures.MEMBER_ID,
            name = DocsFixtures.MEMBER_NAME,
            email = DocsFixtures.MEMBER_EMAIL,
            image = "https://cdn.heymoa.com/profiles/member.png",
        )

        mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.name").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.email").value(DocsFixtures.MEMBER_EMAIL))
            .andExpect(jsonPath("$.data.image").value("https://cdn.heymoa.com/profiles/member.png"))
            .andExpect(jsonPath("$.error").isEmpty)
            .andDo(
                document(
                    identifier = "getCurrentUser_Success",
                    resourceDetails = resourceDetails()
                        .tag("Users")
                        .summary("현재 사용자 조회")
                        .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                        .responseSchema(Schema("CurrentUserResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.userId")
                                    .description("사용자의 13자리 TSID")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        example = DocsFixtures.MEMBER_ID,
                                        pattern = DocsFixtures.TSID_PATTERN,
                                        minLength = 13,
                                        maxLength = 13,
                                    ),
                                fieldWithPath("data.name")
                                    .description("사용자 이름")
                                    .docsField(JsonFieldType.STRING, example = DocsFixtures.MEMBER_NAME),
                                fieldWithPath("data.email")
                                    .description("사용자 이메일")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = DocsFixtures.MEMBER_EMAIL,
                                        format = "email",
                                    ),
                                fieldWithPath("data.image")
                                    .description("사용자 프로필 이미지 URL. 등록되지 않은 경우 null")
                                    .docsField(
                                        type = JsonFieldType.STRING,
                                        nullable = true,
                                        example = "https://cdn.heymoa.com/profiles/member.png",
                                        format = "uri",
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `인증 사용자를 찾을 수 없으면 핵심 예외를 응답한다`() {
        every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } throws UserNotFoundException()

        mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty)
            .andExpect(jsonPath("$.error.code").value("USER_NOT_FOUND"))
            .andExpect(jsonPath("$.error.message").value("사용자를 찾을 수 없습니다."))
            .andDo(
                document(
                    identifier = "getCurrentUser_UserNotFoundException",
                    resourceDetails = resourceDetails()
                        .tag("Users")
                        .summary("현재 사용자 조회")
                        .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) }
    }

    @Test
    fun `인증 정보가 없으면 보안 필터가 요청을 거부한다`() {
        mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isUnauthorized)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(false))
            .andExpect(jsonPath("$.data").isEmpty)
            .andExpect(jsonPath("$.error.code").value("UNAUTHORIZED"))
            .andExpect(jsonPath("$.error.message").value("인증이 필요합니다."))
            .andDo(
                document(
                    identifier = "getCurrentUser_Unauthorized",
                    resourceDetails = resourceDetails()
                        .tag("Users")
                        .summary("현재 사용자 조회")
                        .description("현재 인증된 사용자의 기본 정보를 조회한다.")
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getCurrentUserInfoService(any()) }
    }
}
