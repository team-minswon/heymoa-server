package com.heymoa.feedback.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.feedback.application.CreateFeedbackService
import com.heymoa.feedback.application.ListMyFeedbacksService
import com.heymoa.feedback.application.MarkFeedbackAnswersSeenService
import com.heymoa.feedback.application.exception.FeedbackRateLimitedException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class FeedbackControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var createFeedback: CreateFeedbackService

    @Autowired private lateinit var listMyFeedbacks: ListMyFeedbacksService

    @Autowired private lateinit var markAnswersSeen: MarkFeedbackAnswersSeenService

    private fun unanswered() = Feedback.restore(
        FEEDBACK_ID,
        DocsFixtures.MEMBER_ID,
        FeedbackKind.INCIDENT,
        MESSAGE,
        null,
        null,
        null,
        DocsFixtures.OCCURRED_AT,
    )

    private fun answeredSeen() = Feedback.restore(
        SEEN_ID,
        DocsFixtures.MEMBER_ID,
        FeedbackKind.QUESTION,
        MESSAGE,
        "안내드렸습니다.",
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
        DocsFixtures.OCCURRED_AT,
    )

    private fun answeredUnseen() = Feedback.restore(
        FEEDBACK_ID,
        DocsFixtures.MEMBER_ID,
        FeedbackKind.INCIDENT,
        MESSAGE,
        "확인했습니다.",
        DocsFixtures.OCCURRED_AT,
        null,
        DocsFixtures.OCCURRED_AT,
    )

    private fun feedbackFields(prefix: String) = arrayOf(
        tsidField("$prefix.feedbackId", "문의 식별자", FEEDBACK_ID),
        fieldWithPath("$prefix.kind").description("문의 종류")
            .docsField(JsonFieldType.STRING, example = "INCIDENT", enumValues = FeedbackKind.entries.map { it.name }),
        fieldWithPath("$prefix.message").description("보낸 내용")
            .docsField(JsonFieldType.STRING, example = MESSAGE, maxLength = Feedback.MAX_MESSAGE_LENGTH),
        fieldWithPath("$prefix.answer").description("운영자의 답변. 아직 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                nullable = true,
                optional = true,
                contractRequired = true,
                example = "확인했습니다.",
            ),
        fieldWithPath("$prefix.answeredAt").description("답변한 시각. 답변이 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                contractRequired = true,
                format = "date-time",
                example = DocsFixtures.OCCURRED_AT.toString(),
            ),
        fieldWithPath("$prefix.answerSeen")
            .description(
                "지금 답변을 읽었나. 답변이 없으면 false. 운영자가 답을 고쳐 answeredAt 이 늦어지면 다시 false. " +
                    "새 답변 수 = answer 가 있고 answerSeen 이 false 인 항목 수",
            )
            .docsField(JsonFieldType.BOOLEAN, example = false),
        instantField("$prefix.createdAt", "접수 시각"),
    )

    @Test
    @WithMockMember
    fun `문의를 접수한다`() {
        every { createFeedback(DocsFixtures.MEMBER_ID, FeedbackKind.INCIDENT, MESSAGE) } returns unanswered()

        mockMvc.perform(
            post("/v1/feedbacks").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"kind":"INCIDENT","message":"$MESSAGE"}"""),
        )
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.feedbackId").value(FEEDBACK_ID))
            .andDo(
                document(
                    identifier = "createFeedback_Success",
                    resourceDetails = createResource("FeedbackResponse"),
                    snippets = arrayOf(
                        requestFields(*createRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*feedbackFields("data")).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `시간당 한도를 넘기면 429 다`() {
        every { createFeedback(any(), any(), any()) } throws FeedbackRateLimitedException()

        mockMvc.perform(
            post("/v1/feedbacks").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"kind":"OTHER","message":"안녕하세요"}"""),
        )
            .andExpect(status().isTooManyRequests)
            .andExpect(jsonPath("$.error.code").value("FEEDBACK_RATE_LIMITED"))
            .andDo(createError("createFeedback_FeedbackRateLimitedException"))
    }

    @Test
    @WithMockMember
    fun `빈 내용이면 서비스를 부르지 않고 잘못된 요청이다`() {
        mockMvc.perform(
            post("/v1/feedbacks").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"kind":"OTHER","message":"   "}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(createError("createFeedback_BadRequest"))

        verify(exactly = 0) { createFeedback(any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `내 문의를 최신순으로 조회한다`() {
        every { listMyFeedbacks(DocsFixtures.MEMBER_ID) } returns listOf(answeredUnseen(), answeredSeen(), unanswered())

        mockMvc.perform(get("/v1/feedbacks").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.feedbacks[0].feedbackId").value(FEEDBACK_ID))
            .andExpect(jsonPath("$.data.feedbacks[0].answerSeen").value(false))
            .andExpect(jsonPath("$.data.feedbacks[1].answerSeen").value(true))
            .andExpect(jsonPath("$.data.feedbacks[2].answerSeen").value(false))
            .andDo(
                document(
                    identifier = "getMyFeedbacks_Success",
                    resourceDetails = resourceDetails().tag("Feedbacks").summary("내 문의 조회")
                        .description("내가 보낸 문의와 운영자의 답변을 최신순 최대 50건으로 돌려준다.")
                        .responseSchema(Schema("FeedbackListResponse")),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.feedbacks").description("내 문의. 최신순 최대 50건")
                                    .docsField(JsonFieldType.ARRAY),
                                *feedbackFields("data.feedbacks[]"),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `내 답변을 읽음으로 한다`() {
        every { markAnswersSeen(DocsFixtures.MEMBER_ID) } returns 1

        mockMvc.perform(post("/v1/feedbacks/answers/seen"))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "markFeedbackAnswersSeen_Success",
                    resourceDetails = resourceDetails().tag("Feedbacks").summary("내 문의 답변 읽음 처리")
                        .description(
                            "내 문의 중 답변이 있고 아직 안 읽은 것을 전부 읽음으로 한다. 본문 없음. 멱등이라 다시 불러도 204. " +
                                "남의 문의는 바꾸지 않는다.",
                        ),
                ),
            )

        verify(exactly = 1) { markAnswersSeen(DocsFixtures.MEMBER_ID) }
    }

    private fun createResource(responseSchema: String) = resourceDetails().tag("Feedbacks").summary("문의·피드백 접수")
        .description(
            "문의를 저장하고 운영 알림을 보낸다. 사용자당 시간당 5건까지이고, 넘기면 429(FEEDBACK_RATE_LIMITED)다. " +
                "message 가 비었거나 1500자를 넘는 등 본문이 검증을 통과하지 못하면 400(BAD_REQUEST)이다.",
        )
        .requestSchema(Schema("CreateFeedbackRequest"))
        .responseSchema(Schema(responseSchema))

    private fun createRequestFields() = arrayOf(
        fieldWithPath("kind").description("문의 종류")
            .docsField(JsonFieldType.STRING, example = "INCIDENT", enumValues = FeedbackKind.entries.map { it.name }),
        fieldWithPath("message").description("내용. 앞뒤 공백을 뺀 길이가 1~1500자")
            .docsField(JsonFieldType.STRING, example = MESSAGE, minLength = 1, maxLength = Feedback.MAX_MESSAGE_LENGTH),
    )

    private fun createError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = createResource("AppErrorResponse"),
        snippets = arrayOf(
            requestFields(*createRequestFields()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private companion object {
        const val FEEDBACK_ID = "0HZX2K7M9Q4AJ"
        const val SEEN_ID = "0HZX2K7M9Q4AK"
        const val MESSAGE = "녹음이 자꾸 끊겨요"
    }
}
