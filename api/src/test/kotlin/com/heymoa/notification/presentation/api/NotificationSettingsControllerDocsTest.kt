package com.heymoa.notification.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.ResourceSnippetDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.notification.application.ChangeMarketingConsentService
import com.heymoa.notification.application.ChangeNotificationMutesService
import com.heymoa.notification.application.ChangeNotificationPreferenceService
import com.heymoa.notification.application.GetNotificationSettingsService
import com.heymoa.notification.application.ResetNotificationSettingsService
import com.heymoa.notification.application.exception.NotificationPreferenceNotChangeableException
import com.heymoa.notification.domain.MarketingConsent
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationChannel.EMAIL
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationKind.MEETING_PAUSED_REMINDER
import com.heymoa.notification.domain.NotificationKind.WORKSPACE_INVITATION
import com.heymoa.notification.domain.NotificationSettings
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class NotificationSettingsControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getNotificationSettingsService: GetNotificationSettingsService

    @Autowired
    private lateinit var changeNotificationMutesService: ChangeNotificationMutesService

    @Autowired
    private lateinit var changeNotificationPreferenceService: ChangeNotificationPreferenceService

    @Autowired
    private lateinit var resetNotificationSettingsService: ResetNotificationSettingsService

    @Autowired
    private lateinit var changeMarketingConsentService: ChangeMarketingConsentService

    /** 선택 메일을 모두 끄고 중지된 회의 메일을 끈 상태. 선택 값(enabled)과 실제 수신(effective)이 갈리는 모습을 보인다. */
    private val customized = NotificationSettings(
        muteAll = false,
        muteEmail = true,
        choices = mapOf((MEETING_PAUSED_REMINDER to EMAIL) to false),
        marketingEmail = MarketingConsent(false, Instant.parse("2026-10-20T01:00:00Z")),
    )

    private fun settingsFields(): Array<FieldDescriptor> = AppResponseDocumentation.successResponseFields(
        fieldWithPath("data.muteAll").description("인앱 알림 모두 끄기. 켜져 있으면 선택 알림을 인앱(웹)으로만 받지 않는다. 메일에는 영향이 없다")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.muteEmail").description("메일 모두 끄기. 켜져 있으면 선택 메일을 받지 않는다. 인앱(웹) 알림에는 영향이 없다")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.items").description("설정 화면의 종류별 줄. 설정을 공유하는 종류(자동 종료 안내)는 따로 나오지 않는다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.items[].type").description("알림 종류").docsField(
            JsonFieldType.STRING,
            example = "MEETING_PAUSED_REMINDER",
            enumValues = NotificationKind.entries.map { it.name },
        ),
        fieldWithPath("data.items[].required").description("필수 알림. 설정과 관계없이 항상 받고 바꿀 수 없다(잠금)")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.items[].channels").description("채널별 값. 늘 WEB·EMAIL 순서로 둘이다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.items[].channels[].channel").description("채널").docsField(
            JsonFieldType.STRING,
            example = "EMAIL",
            enumValues = NotificationChannel.entries.map { it.name },
        ),
        fieldWithPath("data.items[].channels[].provided").description("이 종류를 이 채널로 보내는가. false 면 화면에 「—」")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.items[].channels[].enabled")
            .description("사용자의 선택. 고른 적이 없으면 기본값이다. 전체 끄기는 이 값을 지우지 않고 가린다")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.items[].channels[].effective").description("전체 끄기까지 반영해 지금 실제로 받는가")
            .docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("data.marketingEmail").description("광고성 정보(제품 소식·혜택 메일) 수신 동의. 서비스 알림과 별개이고 기본은 동의하지 않음")
            .docsField(JsonFieldType.OBJECT),
        fieldWithPath("data.marketingEmail.agreed").description("수신 동의 여부. 두 전체 끄기·기본값으로 되돌리기와 무관하다")
            .docsField(JsonFieldType.BOOLEAN),
        instantField("data.marketingEmail.changedAt", "마지막으로 동의·거부한 시각. 바꾼 적이 없으면 null", nullable = true),
    ).toTypedArray()

    private fun resource(
        summary: String,
        description: String,
        request: String?,
        response: String,
    ): ResourceSnippetDetails = resourceDetails()
        .tag("NotificationSettings")
        .summary(summary)
        .description(description)
        .let { if (request == null) it else it.requestSchema(Schema(request)) }
        .responseSchema(Schema(response))

    @Test
    @WithMockMember
    fun `알림 설정을 조회한다`() {
        every { getNotificationSettingsService(DocsFixtures.MEMBER_ID) } returns customized

        mockMvc.perform(get("/v1/notification-settings").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[0].type").value("WORKSPACE_INVITATION"))
            .andExpect(jsonPath("$.data.items[2].channels[1].enabled").value(false))
            .andDo(
                document(
                    identifier = "getNotificationSettings_Success",
                    resourceDetails = resource(GET_SUMMARY, GET_DESCRIPTION, null, "NotificationSettingsResponse"),
                    snippets = arrayOf(responseFields(*settingsFields())),
                ),
            )
    }

    private val mutesFields = requestFields(
        fieldWithPath("muteAll").description("인앱 알림 모두 끄기(인앱만, 메일과 독립)").docsField(JsonFieldType.BOOLEAN),
        fieldWithPath("muteEmail").description("메일 모두 끄기(메일만, 인앱과 독립)").docsField(JsonFieldType.BOOLEAN),
    )

    @Test
    @WithMockMember
    fun `두 전체 끄기를 바꾸고 바뀐 설정을 돌려준다`() {
        every { changeNotificationMutesService(DocsFixtures.MEMBER_ID, false, true) } returns customized

        mockMvc.perform(
            put("/v1/notification-settings").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"muteAll":false,"muteEmail":true}"""),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.muteEmail").value(true))
            .andDo(
                document(
                    identifier = "updateNotificationMutes_Success",
                    resourceDetails = resource(
                        MUTES_SUMMARY,
                        MUTES_DESCRIPTION,
                        "UpdateNotificationMutesRequest",
                        "NotificationSettingsResponse",
                    ),
                    snippets = arrayOf(mutesFields, responseFields(*settingsFields())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `전체 끄기 값이 빠지면 바꾸지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            put("/v1/notification-settings").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"muteAll":true}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "updateNotificationMutes_BadRequest",
                    resourceDetails = resource(
                        MUTES_SUMMARY,
                        MUTES_DESCRIPTION,
                        "UpdateNotificationMutesRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )

        verify(exactly = 0) { changeNotificationMutesService(any(), any(), any()) }
    }

    private val itemFields = requestFields(
        fieldWithPath("type").description("알림 종류. 필수 종류와 설정을 공유하는 종류는 거절한다").docsField(
            JsonFieldType.STRING,
            example = "MEETING_PAUSED_REMINDER",
            enumValues = NotificationKind.entries.map { it.name },
        ),
        fieldWithPath("channel").description("채널. 그 종류가 제공하지 않는 채널은 거절한다").docsField(
            JsonFieldType.STRING,
            example = "EMAIL",
            enumValues = NotificationChannel.entries.map { it.name },
        ),
        fieldWithPath("enabled").description("받을지 여부").docsField(JsonFieldType.BOOLEAN),
    )

    private fun itemRequest(type: NotificationKind) = put(
        "/v1/notification-settings/items",
    ).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
        .content("""{"type":"$type","channel":"EMAIL","enabled":false}""")

    @Test
    @WithMockMember
    fun `알림 하나를 바꾸고 바뀐 설정을 돌려준다`() {
        every {
            changeNotificationPreferenceService(DocsFixtures.MEMBER_ID, MEETING_PAUSED_REMINDER, EMAIL, false)
        } returns customized

        mockMvc.perform(itemRequest(MEETING_PAUSED_REMINDER))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.items[2].channels[1].effective").value(false))
            .andDo(
                document(
                    identifier = "updateNotificationPreference_Success",
                    resourceDetails = resource(
                        ITEM_SUMMARY,
                        ITEM_DESCRIPTION,
                        "UpdateNotificationPreferenceRequest",
                        "NotificationSettingsResponse",
                    ),
                    snippets = arrayOf(itemFields, responseFields(*settingsFields())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `필수 종류나 제공하지 않는 채널은 바꾸지 않고 잘못된 요청이다`() {
        every {
            changeNotificationPreferenceService(DocsFixtures.MEMBER_ID, WORKSPACE_INVITATION, EMAIL, false)
        } throws NotificationPreferenceNotChangeableException()

        mockMvc.perform(itemRequest(WORKSPACE_INVITATION))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "updateNotificationPreference_NotificationPreferenceNotChangeableException",
                    resourceDetails = resource(
                        ITEM_SUMMARY,
                        ITEM_DESCRIPTION,
                        "UpdateNotificationPreferenceRequest",
                        "AppErrorResponse",
                    ),
                    snippets = arrayOf(responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `기본값으로 되돌리고 되돌린 설정을 돌려준다`() {
        every { resetNotificationSettingsService(DocsFixtures.MEMBER_ID) } returns
            NotificationSettings(marketingEmail = MarketingConsent(true, Instant.parse(CHANGED_AT)))

        mockMvc.perform(delete("/v1/notification-settings").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.muteAll").value(false))
            .andExpect(jsonPath("$.data.items[2].channels[1].enabled").value(true))
            .andExpect(jsonPath("$.data.marketingEmail.agreed").value(true))
            .andDo(
                document(
                    identifier = "resetNotificationSettings_Success",
                    resourceDetails = resource(RESET_SUMMARY, RESET_DESCRIPTION, null, "NotificationSettingsResponse"),
                    snippets = arrayOf(responseFields(*settingsFields())),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `광고성 정보 수신 동의를 바꾸고 바뀐 설정을 돌려준다`() {
        every { changeMarketingConsentService(DocsFixtures.MEMBER_ID, true) } returns
            customized.copy(marketingEmail = MarketingConsent(true, Instant.parse(CHANGED_AT)))

        mockMvc.perform(
            put("/v1/notification-settings/marketing-email").contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON).content("""{"agreed":true}"""),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.marketingEmail.agreed").value(true))
            .andExpect(jsonPath("$.data.marketingEmail.changedAt").value(CHANGED_AT))
            .andDo(
                document(
                    identifier = "updateMarketingConsent_Success",
                    resourceDetails = resource(
                        MARKETING_SUMMARY,
                        MARKETING_DESCRIPTION,
                        "UpdateMarketingConsentRequest",
                        "NotificationSettingsResponse",
                    ),
                    snippets = arrayOf(
                        requestFields(
                            fieldWithPath("agreed").description("제품 소식·혜택 메일을 받을지 여부").docsField(JsonFieldType.BOOLEAN),
                        ),
                        responseFields(*settingsFields()),
                    ),
                ),
            )
    }

    private companion object {
        const val CHANGED_AT = "2026-10-25T13:30:00Z"
        const val GET_SUMMARY = "알림 설정 조회"
        const val GET_DESCRIPTION =
            "내 알림 설정을 종류·채널별로 조회한다. 모든 워크스페이스에 같이 적용된다. 고른 적이 없는 값은 기본값이다 — " +
                "선택 알림은 웹 켜짐·메일 꺼짐이고 중지된 회의 메일만 켜짐이다."
        const val MUTES_SUMMARY = "알림 전체 끄기 변경"
        const val MUTES_DESCRIPTION =
            "인앱 알림 모두 끄기(muteAll, 인앱만)·메일 모두 끄기(muteEmail, 메일만)를 함께 바꾸고 바뀐 설정을 돌려준다. " +
                "두 값은 채널별로 서로 독립이다. 종류별 선택은 지우지 않아 풀면 이전 선택이 돌아온다."
        const val ITEM_SUMMARY = "알림 하나 변경"
        const val ITEM_DESCRIPTION =
            "(종류, 채널) 하나를 켜고 끄고 바뀐 설정을 돌려준다. 같은 값을 다시 보내도 결과가 같다. 필수 종류, 그 종류가 제공하지 " +
                "않는 채널, 다른 종류의 설정을 따르는 종류는 400 BAD_REQUEST 로 거절한다. 중지된 회의 메일(MEETING_PAUSED_REMINDER)은 " +
                "자동 종료 안내 메일도 함께 켜고 끈다."
        const val MARKETING_SUMMARY = "광고성 정보 수신 동의 변경"
        const val MARKETING_DESCRIPTION =
            "제품 소식·혜택 메일(광고성 정보) 수신에 동의하거나 거부하고 바뀐 설정을 돌려준다. 실제로 바뀌면 그 시각을 적고 처리 결과 " +
                "확인 메일을 보낸다. 같은 값을 다시 보내면 아무것도 바꾸지 않고 메일도 보내지 않는다."
        const val RESET_SUMMARY = "알림 설정 기본값으로 되돌리기"
        const val RESET_DESCRIPTION =
            "종류별 선택을 지우고 두 전체 끄기를 풀어 기본값으로 되돌린 설정을 돌려준다. 멱등이고 필수 알림과 광고성 정보 수신 동의는 " +
                "영향이 없다."
    }
}
