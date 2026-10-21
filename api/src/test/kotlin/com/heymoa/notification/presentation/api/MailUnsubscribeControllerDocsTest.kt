package com.heymoa.notification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.notification.application.GetMailUnsubscribeService
import com.heymoa.notification.application.UnsubscribeMailService
import com.heymoa.notification.application.dto.MailUnsubscribeResult
import com.heymoa.notification.application.dto.UnsubscribeVia
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.MailUnsubscribeRateLimitedException
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** 로그인 없이 부르는 공개 경로다. 검사에 `@WithMockMember` 를 달지 않는다 — 쿠키·CSRF 없이 토큰만으로 통과해야 한다. */
class MailUnsubscribeControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getMailUnsubscribeService: GetMailUnsubscribeService

    @Autowired
    private lateinit var unsubscribeMailService: UnsubscribeMailService

    private fun result(unsubscribed: Boolean) =
        MailUnsubscribeResult(MEETING_PAUSED_REMINDER, "al***@example.com", unsubscribed, autoEndActive = true)

    private val tokenParameter = queryParameters(
        parameterWithName("t")
            .description("메일 링크의 서명 토큰. 응답·로그에 다시 싣지 않는다")
            .docsParameter(example = TOKEN),
    )

    private fun fields() = responseFields(
        *AppResponseDocumentation.successResponseFields(
            fieldWithPath("data.kind").description("꺼지는 설정 항목. 자동 종료 안내 메일의 링크여도 리마인더 항목이다").docsField(
                JsonFieldType.STRING,
                example = "MEETING_PAUSED_REMINDER",
                enumValues = NotificationKind.entries.map { it.name },
            ),
            fieldWithPath("data.email").description("계정 이메일의 일부를 가린 값").docsField(
                JsonFieldType.STRING,
                example = "al***@example.com",
            ),
            fieldWithPath("data.unsubscribed").description("그 설정 항목의 메일이 꺼져 있는가. POST 응답은 늘 true 다")
                .docsField(JsonFieldType.BOOLEAN),
            fieldWithPath("data.autoEndActive")
                .description(
                    "중지된 회의 자동 종료가 실제로 실행 중인가(실행 플래그 켜짐이고 시험 모드 아님). true 면 화면이 " +
                        "「메일을 꺼도 중지된 회의는 일정대로 자동 종료됩니다」를 함께 알린다",
                )
                .docsField(JsonFieldType.BOOLEAN),
        ).toTypedArray(),
    )

    private val errorFields = responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())

    private fun getResource(response: String): ResourceSnippetDetails = resourceDetails()
        .tag("MailUnsubscribe")
        .summary("수신거부 링크 확인")
        .description(
            "메일 수신거부 링크의 토큰을 확인하고 꺼질 설정 항목과 가린 이메일, 이미 꺼져 있는지를 돌려준다. **아무것도 바꾸지 않는다.** " +
                "로그인이 필요 없다.",
        )
        .responseSchema(Schema(response))

    private fun postResource(response: String): ResourceSnippetDetails = resourceDetails()
        .tag("MailUnsubscribe")
        .summary("메일 수신거부")
        .description(
            "토큰의 설정 항목 메일을 끈다(중지된 회의 리마인더와 자동 종료 안내는 한 항목). 멱등이고 리다이렉트하지 않는다. " +
                "로그인·쿠키·CSRF 없이 토큰만으로 동작한다. 메일 앱의 원클릭 요청(RFC 8058)은 본문 " +
                "`List-Unsubscribe=One-Click`(application/x-www-form-urlencoded)을 싣고, 확인 화면의 버튼은 본문 없이 부른다.",
        )
        .responseSchema(Schema(response))

    @Test
    fun `수신거부 링크를 확인한다`() {
        every { getMailUnsubscribeService(TOKEN) } returns result(unsubscribed = false)

        mockMvc.perform(get("/v1/mail/unsubscribe").param("t", TOKEN).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.kind").value("MEETING_PAUSED_REMINDER"))
            .andExpect(jsonPath("$.data.email").value("al***@example.com"))
            .andExpect(jsonPath("$.data.unsubscribed").value(false))
            .andExpect(jsonPath("$.data.autoEndActive").value(true))
            .andDo(
                document(
                    identifier = "getMailUnsubscribe_Success",
                    resourceDetails = getResource("MailUnsubscribeResponse"),
                    snippets = arrayOf(tokenParameter, fields()),
                ),
            )
        verify(exactly = 0) { unsubscribeMailService(any(), any()) }
    }

    @Test
    fun `유효하지 않은 링크는 한 코드로 거절한다`() {
        every { getMailUnsubscribeService(TOKEN) } throws
            InvalidUnsubscribeTokenException(InvalidUnsubscribeTokenException.Reason.BAD_SIGNATURE)

        mockMvc.perform(get("/v1/mail/unsubscribe").param("t", TOKEN).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("UNSUBSCRIBE_LINK_INVALID"))
            .andDo(
                document(
                    identifier = "getMailUnsubscribe_InvalidUnsubscribeTokenException",
                    resourceDetails = getResource("AppErrorResponse"),
                    snippets = arrayOf(tokenParameter, errorFields),
                ),
            )
    }

    @Test
    fun `확인 화면의 버튼으로 메일을 끈다`() {
        every { unsubscribeMailService(TOKEN, UnsubscribeVia.LINK) } returns result(unsubscribed = true)

        mockMvc.perform(post("/v1/mail/unsubscribe?t={t}", TOKEN).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(header().doesNotExist("Location"))
            .andExpect(jsonPath("$.data.unsubscribed").value(true))
            .andDo(
                document(
                    identifier = "unsubscribeMail_Success",
                    resourceDetails = postResource("MailUnsubscribeResponse"),
                    snippets = arrayOf(tokenParameter, fields()),
                ),
            )
    }

    @Test
    fun `메일 앱의 원클릭 요청은 쿠키 없이 끄고 via 를 one_click 으로 넘긴다`() {
        every { unsubscribeMailService(TOKEN, UnsubscribeVia.ONE_CLICK) } returns result(unsubscribed = true)

        mockMvc.perform(
            post("/v1/mail/unsubscribe?t=$TOKEN")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .content("List-Unsubscribe=One-Click"),
        )
            .andExpect(status().isOk)
            .andExpect(header().doesNotExist("Location"))

        verify(exactly = 1) { unsubscribeMailService(TOKEN, UnsubscribeVia.ONE_CLICK) }
    }

    @Test
    fun `같은 사용자의 요청이 너무 많으면 거절한다`() {
        every { unsubscribeMailService(TOKEN, UnsubscribeVia.LINK) } throws MailUnsubscribeRateLimitedException()

        mockMvc.perform(post("/v1/mail/unsubscribe?t={t}", TOKEN).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.error.code").value("UNSUBSCRIBE_RATE_LIMITED"))
            .andDo(
                document(
                    identifier = "unsubscribeMail_MailUnsubscribeRateLimitedException",
                    resourceDetails = postResource("AppErrorResponse"),
                    snippets = arrayOf(tokenParameter, errorFields),
                ),
            )
    }

    private companion object {
        const val TOKEN = "1.dW5zdWJzY3JpYmU6TUVFVElOR19QQVVTRURfUkVNSU5ERVI6MEhaWEVDMU1LNlAyWjoxNzkyMDAwMDAwOjA" +
            ".c2lnbmF0dXJl"
    }
}
