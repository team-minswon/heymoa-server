package com.heymoa.user.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.shared.domain.Language
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.user.application.ChangeUserLanguageService
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.RecordConsentService
import com.heymoa.user.application.dto.CurrentUserInfoProjection
import com.heymoa.user.application.dto.CurrentUserResult
import com.heymoa.user.application.exception.ConsentVersionOutdatedException
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.user.domain.ConsentDocumentType
import com.heymoa.user.domain.ConsentStatus
import com.heymoa.user.domain.ConsentVersion
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.patch
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class UserControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getCurrentUserInfoService: GetCurrentUserInfoService

    @Autowired
    private lateinit var recordConsentService: RecordConsentService

    @Autowired
    private lateinit var changeUserLanguageService: ChangeUserLanguageService

    @Test
    @WithMockMember
    fun `현재 인증된 사용자 정보를 조회한다`() {
        every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } returns CurrentUserResult(
            CurrentUserInfoProjection(
                userId = DocsFixtures.MEMBER_ID,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                image = "https://cdn.heymoa.com/profiles/member.png",
                language = Language.EN,
            ),
            listOf(
                ConsentStatus(ConsentDocumentType.PRIVACY, VERSION, agreed = true),
                ConsentStatus(ConsentDocumentType.TERMS, VERSION, agreed = false),
            ),
        )

        mockMvc.perform(get("/v1/users/me").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.success").value(true))
            .andExpect(jsonPath("$.data.userId").value(DocsFixtures.MEMBER_ID))
            .andExpect(jsonPath("$.data.name").value(DocsFixtures.MEMBER_NAME))
            .andExpect(jsonPath("$.data.email").value(DocsFixtures.MEMBER_EMAIL))
            .andExpect(jsonPath("$.data.image").value("https://cdn.heymoa.com/profiles/member.png"))
            .andExpect(jsonPath("$.data.consentRequired").value(true))
            .andExpect(jsonPath("$.data.consents[1].documentType").value("TERMS"))
            .andExpect(jsonPath("$.data.consents[1].agreed").value(false))
            .andExpect(jsonPath("$.error").isEmpty)
            .andDo(
                document(
                    identifier = "getCurrentUser_Success",
                    resourceDetails = resourceDetails()
                        .tag("Users")
                        .summary("현재 사용자 조회")
                        .description(ME_DESCRIPTION)
                        .responseSchema(Schema("CurrentUserResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *meFields(),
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
                        .description(ME_DESCRIPTION)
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
                        .description(ME_DESCRIPTION)
                        .responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { getCurrentUserInfoService(any()) }
    }

    private fun meFields() = AppResponseDocumentation.successResponseFields(
        fieldWithPath("data.userId")
            .description("사용자의 13자리 TSID")
            .docsField(
                type = JsonFieldType.STRING,
                example = DocsFixtures.MEMBER_ID,
                pattern = DocsFixtures.TSID_PATTERN,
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
        fieldWithPath("data.language")
            .description("계정 화면 언어. 고르지 않았으면 null 이고, 그때 web 은 쿠키 → ko 순으로 정한다")
            .docsField(JsonFieldType.STRING, nullable = true, example = "en", enumValues = listOf("ko", "en")),
        fieldWithPath("data.consentRequired")
            .description(
                "필수 문서 중 하나라도 지금 버전에 동의하지 않았으면 true. " +
                    "true 면 동의를 받고 POST /v1/users/me/consents 를 부른다",
            )
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("data.consents").description("필수 문서마다 지금 버전과 동의 여부. 늘 PRIVACY·TERMS 둘")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.consents[].documentType").description("문서 종류")
            .docsField(
                JsonFieldType.STRING,
                example = "PRIVACY",
                enumValues = ConsentDocumentType.entries.map { it.name },
            ),
        fieldWithPath("data.consents[].currentVersion")
            .description("서버가 정한 지금 문서 버전. 동의를 기록할 때 이 값을 그대로 보낸다")
            .docsField(JsonFieldType.STRING, example = VERSION),
        fieldWithPath("data.consents[].agreed").description("지금 버전에 동의했나")
            .docsField(JsonFieldType.BOOLEAN, example = true),
    ).toTypedArray()

    private fun consentRequest(version: String = VERSION) =
        post("/v1/users/me/consents").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
            .content(
                """{"consents":[{"documentType":"PRIVACY","version":"$version"},""" +
                    """{"documentType":"TERMS","version":"$version"}]}""",
            )

    private val consentRequestFields = requestFields(
        fieldWithPath("consents").description("동의한 문서들. 1~10개").docsField(JsonFieldType.ARRAY),
        fieldWithPath("consents[].documentType").description("문서 종류")
            .docsField(
                JsonFieldType.STRING,
                example = "PRIVACY",
                enumValues = ConsentDocumentType.entries.map {
                    it.name
                },
            ),
        fieldWithPath("consents[].version")
            .description("동의한 문서 버전. 내 정보의 consents[].currentVersion 과 같아야 한다")
            .docsField(
                JsonFieldType.STRING,
                example = VERSION,
                minLength = 1,
                maxLength = ConsentVersion.MAX_VERSION_LENGTH,
            ),
    )

    private fun consentResource(schema: String?) = resourceDetails()
        .tag("Users")
        .summary("필수 문서 동의 기록")
        .description(
            "로그인 직후 개인정보처리방침·이용약관 동의를 기록한다. 멱등이라 같은 버전을 다시 보내도 기록은 하나이고 처음 동의한 " +
                "시각이 남는다. 하나라도 지금 버전이 아니면 아무것도 기록하지 않고 409 CONSENT_VERSION_OUTDATED 다.",
        )
        .requestSchema(Schema("RecordConsentRequest"))
        .let { if (schema == null) it else it.responseSchema(Schema(schema)) }

    @Test
    @WithMockMember
    fun `필수 문서 동의를 기록한다`() {
        every { recordConsentService(DocsFixtures.MEMBER_ID, any()) } returns Unit

        mockMvc.perform(consentRequest())
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "recordConsents_Success",
                    resourceDetails = consentResource(null),
                    snippets = arrayOf(consentRequestFields),
                ),
            )

        verify(exactly = 1) {
            recordConsentService(
                DocsFixtures.MEMBER_ID,
                listOf(
                    ConsentVersion(ConsentDocumentType.PRIVACY, VERSION),
                    ConsentVersion(ConsentDocumentType.TERMS, VERSION),
                ),
            )
        }
    }

    @Test
    @WithMockMember
    fun `지금 버전이 아니면 동의를 기록하지 않는다`() {
        every { recordConsentService(DocsFixtures.MEMBER_ID, any()) } throws ConsentVersionOutdatedException()

        mockMvc.perform(consentRequest("2026-01-01"))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("CONSENT_VERSION_OUTDATED"))
            .andDo(
                document(
                    identifier = "recordConsents_ConsentVersionOutdatedException",
                    resourceDetails = consentResource("AppErrorResponse"),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `동의 문서가 비어 있으면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            post("/v1/users/me/consents").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"consents":[]}"""),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { recordConsentService(any(), any()) }
    }

    @Test
    @WithMockMember
    fun `동의 문서 하나의 버전이 비어 있으면 요소 검증으로 잘못된 요청이다`() {
        mockMvc.perform(consentRequest(version = " ")).andExpect(status().isBadRequest)

        verify(exactly = 0) { recordConsentService(any(), any()) }
    }

    private fun updateResource() = resourceDetails()
        .tag("Users")
        .summary("현재 사용자 변경")
        .description("계정의 화면 언어를 바꾸고 바뀐 내 정보를 돌려준다. 같은 값을 다시 보내도 결과가 같다.")
        .requestSchema(Schema("UpdateCurrentUserRequest"))

    private val updateFields = requestFields(
        fieldWithPath("language").description("화면 언어").docsField(
            JsonFieldType.STRING,
            example = "en",
            enumValues = listOf("ko", "en"),
        ),
    )

    private fun updateRequest(language: String) =
        patch("/v1/users/me").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
            .content("""{"language":"$language"}""")

    @Test
    @WithMockMember
    fun `화면 언어를 바꾸고 바뀐 내 정보를 돌려준다`() {
        every { changeUserLanguageService(DocsFixtures.MEMBER_ID, Language.EN) } returns Unit
        every { getCurrentUserInfoService(DocsFixtures.MEMBER_ID) } returns CurrentUserResult(
            CurrentUserInfoProjection(
                userId = DocsFixtures.MEMBER_ID,
                name = DocsFixtures.MEMBER_NAME,
                email = DocsFixtures.MEMBER_EMAIL,
                image = "https://cdn.heymoa.com/profiles/member.png",
                language = Language.EN,
            ),
            listOf(
                ConsentStatus(ConsentDocumentType.PRIVACY, VERSION, agreed = true),
                ConsentStatus(ConsentDocumentType.TERMS, VERSION, agreed = false),
            ),
        )

        mockMvc.perform(updateRequest("en"))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.language").value("en"))
            .andDo(
                document(
                    identifier = "updateCurrentUser_Success",
                    resourceDetails = updateResource().responseSchema(Schema("CurrentUserResponse")),
                    snippets = arrayOf(updateFields, responseFields(*meFields())),
                ),
            )

        verify(exactly = 1) { changeUserLanguageService(DocsFixtures.MEMBER_ID, Language.EN) }
    }

    @Test
    @WithMockMember
    fun `지원하지 않는 언어는 바꾸지 않고 잘못된 요청이다`() {
        mockMvc.perform(updateRequest("ja"))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.error.details[0].field").value("language"))
            .andDo(
                document(
                    identifier = "updateCurrentUser_BadRequest",
                    resourceDetails = updateResource().responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        updateFields,
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { changeUserLanguageService(any(), any()) }
    }

    private companion object {
        const val VERSION = "2026-10-21"
        const val ME_DESCRIPTION = "현재 인증된 사용자의 기본 정보와 필수 문서(개인정보처리방침·이용약관) 동의 상태를 조회한다."
    }
}
