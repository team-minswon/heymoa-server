package com.heymoa.feedback.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.feedback.application.ListAdminFeedbacksService
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.feedback.application.dto.AdminFeedbackPage
import com.heymoa.feedback.application.dto.AdminFeedbackProjection
import com.heymoa.feedback.application.exception.FeedbackNotFoundException
import com.heymoa.feedback.domain.Feedback
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.docsParameter
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.user.application.OperatorAccessHandler
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.put
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

class AdminFeedbackControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var registerAnswer: RegisterFeedbackAnswerService

    @Autowired private lateinit var listFeedbacks: ListAdminFeedbacksService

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
                    resourceDetails = registerResource("FeedbackAnswerResponse"),
                    snippets = arrayOf(
                        pathParameters(feedbackIdParameter()),
                        requestFields(*registerRequestFields()),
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
            .andDo(registerError("registerFeedbackAnswer_FeedbackNotFoundException"))
    }

    @Test
    @WithMockMember
    fun `빈 답변이면 서비스를 부르지 않고 잘못된 요청이다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        mockMvc.perform(
            put("/v1/admin/feedbacks/{feedbackId}/answer", FEEDBACK_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"answer":"  "}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(registerError("registerFeedbackAnswer_BadRequest"))

        verify(exactly = 0) { registerAnswer(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 답변 등록은 본문을 보기 전에 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        mockMvc.perform(
            put("/v1/admin/feedbacks/{feedbackId}/answer", FEEDBACK_ID)
                .contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON)
                .content("""{"answer":"  "}"""),
        )
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(registerError("registerFeedbackAnswer_NoResourceFoundException"))

        verify(exactly = 0) { registerAnswer(any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 전체 문의 목록을 조회한다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
        every {
            listFeedbacks(DocsFixtures.MEMBER_ID, true, DocsFixtures.OCCURRED_AT, OTHER_FEEDBACK_ID, 100)
        } returns AdminFeedbackPage(listOf(listed()), hasMore = true)

        mockMvc.perform(
            get("/v1/admin/feedbacks")
                .param("answered", "true")
                .param("afterCreatedAt", DocsFixtures.OCCURRED_AT.toString())
                .param("afterFeedbackId", OTHER_FEEDBACK_ID)
                .param("limit", "100")
                .accept(MediaType.APPLICATION_JSON),
        )
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.feedbacks[0].feedbackId").value(FEEDBACK_ID))
            .andExpect(jsonPath("$.data.feedbacks[0].email").value(DocsFixtures.MEMBER_EMAIL))
            .andDo(
                document(
                    identifier = "listAdminFeedbacks_Success",
                    resourceDetails = listResource("AdminFeedbackListResponse"),
                    snippets = arrayOf(
                        queryParameters(*listParameters()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.feedbacks").description("문의 목록. 접수 최신순 한 쪽")
                                    .docsField(JsonFieldType.ARRAY),
                                tsidField("data.feedbacks[].feedbackId", "문의 식별자", FEEDBACK_ID),
                                fieldWithPath("data.feedbacks[].kind").description("문의 종류")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "QUESTION",
                                        enumValues = FeedbackKind.entries.map { it.name },
                                    ),
                                fieldWithPath("data.feedbacks[].message").description("문의 내용")
                                    .docsField(JsonFieldType.STRING, example = MESSAGE),
                                instantField("data.feedbacks[].createdAt", "접수 시각"),
                                fieldWithPath("data.feedbacks[].answer").description("답변. 아직 없으면 null")
                                    .docsField(JsonFieldType.STRING, nullable = true, example = ANSWER),
                                instantField("data.feedbacks[].answeredAt", "답변 시각. 답변이 없으면 null", nullable = true),
                                instantField(
                                    "data.feedbacks[].answerSeenAt",
                                    "사용자가 답변을 읽은 시각. 읽지 않았으면 null",
                                    nullable = true,
                                ),
                                tsidField("data.feedbacks[].userId", "문의한 사용자 식별자", DocsFixtures.OTHER_MEMBER_ID),
                                fieldWithPath("data.feedbacks[].name").description("문의한 사용자 이름")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        example = DocsFixtures.MEMBER_NAME,
                                    ),
                                fieldWithPath("data.feedbacks[].email").description("문의한 사용자 이메일")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        nullable = true,
                                        example = DocsFixtures.MEMBER_EMAIL,
                                    ),
                                fieldWithPath("data.hasMore").description("다음 쪽이 있는가")
                                    .docsField(JsonFieldType.BOOLEAN, example = true),
                                instantField(
                                    "data.nextCreatedAt",
                                    "다음 쪽 커서(afterCreatedAt). 다음 쪽이 없으면 null",
                                    nullable = true,
                                ),
                                tsidField(
                                    "data.nextFeedbackId",
                                    "다음 쪽 커서(afterFeedbackId). 다음 쪽이 없으면 null",
                                    FEEDBACK_ID,
                                    nullable = true,
                                ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `문의 목록의 쪽 크기가 범위 밖이면 서비스를 부르지 않고 잘못된 요청이다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true

        mockMvc.perform(get("/v1/admin/feedbacks").param("limit", "501").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(listError("listAdminFeedbacks_BadRequest"))

        verify(exactly = 0) { listFeedbacks(any(), any(), any(), any(), any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 문의 목록은 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        mockMvc.perform(get("/v1/admin/feedbacks").accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(listError("listAdminFeedbacks_NoResourceFoundException"))

        verify(exactly = 0) { listFeedbacks(any(), any(), any(), any(), any()) }
    }

    private fun registerResource(responseSchema: String) = resourceDetails().tag("Feedbacks").summary("문의 답변 등록(운영자)")
        .description(
            "운영자가 문의에 답변을 등록한다. 다시 부르면 답변을 고치고 답변 시각을 새로 적는다. " +
                "처음 등록하면 사용자에게 알리고(인앱 알림·메일, 각각 사용자 알림 설정을 따른다), " +
                "고칠 때는 renotify 가 true 일 때만 다시 알린다. " +
                "로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 본문 검증보다 먼저 " +
                "이 서버에 없는 경로와 같은 404(NOT_FOUND)다. 문의가 없으면 404(FEEDBACK_NOT_FOUND)다.",
        )
        .requestSchema(Schema("RegisterFeedbackAnswerRequest"))
        .responseSchema(Schema(responseSchema))

    private fun feedbackIdParameter() = tsidParameter("feedbackId", "답변할 문의 식별자", FEEDBACK_ID)

    private fun registerRequestFields() = arrayOf(
        fieldWithPath("answer").description("답변. 앞뒤 공백을 뺀 길이가 1~3000자")
            .docsField(JsonFieldType.STRING, example = ANSWER, minLength = 1, maxLength = Feedback.MAX_ANSWER_LENGTH),
        fieldWithPath("renotify")
            .description("이미 답한 문의를 고칠 때 다시 알릴지. 기본 false. 처음 등록은 이 값과 관계없이 알린다")
            .docsField(JsonFieldType.BOOLEAN, optional = true, example = false),
    )

    private fun registerError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = registerResource("AppErrorResponse"),
        snippets = arrayOf(
            pathParameters(feedbackIdParameter()),
            requestFields(*registerRequestFields()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun listResource(responseSchema: String) = resourceDetails().tag("Feedbacks").summary("문의 목록(운영자)")
        .description(
            "모든 사용자의 문의를 접수 최신순으로 준다. answered 로 답한 것·안 한 것만 거른다. " +
                "로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 이 서버에 없는 경로와 같은 404(NOT_FOUND)다.",
        )
        .responseSchema(Schema(responseSchema))

    private fun listParameters() = arrayOf(
        parameterWithName("answered")
            .description("true 면 답한 문의만, false 면 아직 답하지 않은 문의만. 없으면 전부")
            .docsParameter(optional = true, example = true),
        parameterWithName("afterCreatedAt")
            .description("이 접수 시각보다 **먼저** 접수된 문의부터. afterFeedbackId 와 함께 보낸다")
            .docsParameter(optional = true, format = "date-time"),
        parameterWithName("afterFeedbackId")
            .description("커서의 짝. 같은 접수 시각 안에서 이 id 보다 작은 것부터")
            .docsParameter(optional = true, pattern = DocsFixtures.TSID_PATTERN),
        parameterWithName("limit")
            .description("쪽당 항목 수. 없으면 100")
            .docsParameter(optional = true, example = 100, minimum = 1, maximum = 500),
    )

    private fun listError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = listResource("AppErrorResponse"),
        snippets = arrayOf(
            queryParameters(*listParameters()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun listed() = AdminFeedbackProjection(
        feedbackId = FEEDBACK_ID,
        kind = FeedbackKind.QUESTION,
        message = MESSAGE,
        createdAt = DocsFixtures.OCCURRED_AT,
        answer = ANSWER,
        answeredAt = DocsFixtures.OCCURRED_AT,
        answerSeenAt = DocsFixtures.OCCURRED_AT,
        userId = DocsFixtures.OTHER_MEMBER_ID,
        userName = DocsFixtures.MEMBER_NAME,
        userEmail = DocsFixtures.MEMBER_EMAIL,
    )

    companion object {
        const val FEEDBACK_ID = "0HZX2K7M9Q4AJ"
        const val ANSWER = "왼쪽 위 녹음 버튼을 누르면 됩니다."
        const val OTHER_FEEDBACK_ID = "0HZX2K7M9Q4AK"
        const val MESSAGE = "녹음은 어떻게 시작하나요?"
    }
}
