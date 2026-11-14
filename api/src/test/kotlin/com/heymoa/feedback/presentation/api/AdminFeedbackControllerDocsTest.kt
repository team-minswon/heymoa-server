package com.heymoa.feedback.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.application.exception.FeedbackNotFoundException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.user.application.OperatorAccessHandler
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AdminFeedbackControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var registerAnswer: RegisterFeedbackAnswerService

    @Autowired private lateinit var operators: OperatorAccessHandler

    private fun answered() = Feedback.restore(
        FEEDBACK_ID,
        DocsFixtures.MEMBER_ID,
        FeedbackKind.QUESTION,
        "녹음은 어떻게 시작하나요?",
        ANSWER,
        DocsFixtures.OCCURRED_AT,
        null,
        DocsFixtures.OCCURRED_AT,
    )

    @Test
    @WithMockMember
    fun `운영자가 문의 답변을 등록한다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        every { registerAnswer(DocsFixtures.MEMBER_ID, FEEDBACK_ID, ANSWER, false) } returns
            RegisterFeedbackAnswerService.Result(answered(), notified = true)

        mockMvc.perform(
            put("/v1/admin/feedbacks/{feedbackId}/answer", FEEDBACK_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"answer":"$ANSWER","renotify":false}"""),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.notified").value(true))
            .andDo(
                document(
                    identifier = "registerFeedbackAnswer_Success",
                    resourceDetails = resourceDetails().tag("Feedbacks").summary("문의 답변 등록(운영자)")
                        .description(
                            "운영자가 문의에 답변을 등록한다. 다시 부르면 답변을 고치고 답변 시각을 새로 적는다. " +
                                "처음 등록하면 사용자에게 알리고(인앱 알림·메일, 각각 사용자 알림 설정을 따른다), " +
                                "고칠 때는 renotify 가 true 일 때만 다시 알린다. " +
                                "로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 본문 검증보다 먼저 " +
                                "이 서버에 없는 경로와 같은 404(NOT_FOUND)다.",
                        )
                        .requestSchema(Schema("RegisterFeedbackAnswerRequest"))
                        .responseSchema(Schema("FeedbackAnswerResponse")),
                    snippets = arrayOf(
                        pathParameters(tsidParameter("feedbackId", "답변할 문의 식별자", FEEDBACK_ID)),
                        requestFields(
                            fieldWithPath("answer").description("답변. 앞뒤 공백을 뺀 길이가 1~3000자")
                                .docsField(
                                    JsonFieldType.STRING,
                                    example = ANSWER,
                                    minLength = 1,
                                    maxLength = Feedback.MAX_ANSWER_LENGTH,
                                ),
                            fieldWithPath("renotify")
                                .description("이미 답한 문의를 고칠 때 다시 알릴지. 기본 false. 처음 등록은 이 값과 관계없이 알린다")
                                .docsField(JsonFieldType.BOOLEAN, optional = true, example = false),
                        ),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.feedbackId", "문의 식별자", FEEDBACK_ID),
                                instantField("data.answeredAt", "답변 시각(DB 시계)"),
                                fieldWithPath("data.notified")
                                    .description("이번 등록이 알림을 냈는가. 실제 수신 여부는 사용자 알림 설정이 정한다")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `문의가 없으면 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        every { registerAnswer(any(), any(), any(), any()) } throws FeedbackNotFoundException()

        mockMvc.perform(
            put("/v1/admin/feedbacks/{feedbackId}/answer", FEEDBACK_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"answer":"$ANSWER"}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("FEEDBACK_NOT_FOUND"))
    }

    @Test
    @WithMockMember
    fun `빈 답변이면 서비스를 부르지 않고 잘못된 요청이다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        mockMvc.perform(
            put("/v1/admin/feedbacks/{feedbackId}/answer", FEEDBACK_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"answer":"  "}"""),
        ).andExpect(status().isBadRequest)

        verify(exactly = 0) { registerAnswer(any(), any(), any(), any()) }
    }

    companion object {
        const val FEEDBACK_ID = "0HZX2K7M9Q4AJ"
        const val ANSWER = "왼쪽 위 녹음 버튼을 누르면 됩니다."
    }
}
