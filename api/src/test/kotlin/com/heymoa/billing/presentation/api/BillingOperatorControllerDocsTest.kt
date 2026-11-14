package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.AcknowledgeBillingReviewService
import com.heymoa.billing.application.BillingReview
import com.heymoa.billing.application.GetBillingReviewsService
import com.heymoa.billing.application.RequestOperatorRefundService
import com.heymoa.billing.application.ResolveChargeAttemptService
import com.heymoa.billing.application.ResolveRefundService
import com.heymoa.billing.application.dto.AcknowledgeBillingReviewCommand
import com.heymoa.billing.application.dto.BillingRefundRequested
import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.application.dto.RequestOperatorRefundCommand
import com.heymoa.billing.application.dto.ResolveChargeAttemptCommand
import com.heymoa.billing.application.dto.ResolveRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.BillingOperatorAction
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.domain.Refund
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.presentation.api.dto.CreateBillingSetupRequest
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
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessRequest
import org.springframework.restdocs.operation.preprocess.Preprocessors.preprocessResponse
import org.springframework.restdocs.operation.preprocess.Preprocessors.prettyPrint
import org.springframework.restdocs.operation.preprocess.Preprocessors.replacePattern
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.restdocs.snippet.Snippet
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.util.regex.Pattern

class BillingOperatorControllerDocsTest : AbstractDocsTest() {
    @Autowired private lateinit var operators: OperatorAccessHandler

    @Autowired private lateinit var getBillingReviewsService: GetBillingReviewsService

    @Autowired private lateinit var requestOperatorRefundService: RequestOperatorRefundService

    @Autowired private lateinit var resolveChargeAttemptService: ResolveChargeAttemptService

    @Autowired private lateinit var resolveRefundService: ResolveRefundService

    @Autowired private lateinit var acknowledgeBillingReviewService: AcknowledgeBillingReviewService

    @BeforeEach
    fun operator() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns true
    }

    // ── GET /v1/billing/operator/reviews ─────────────────────────────────────

    @Test
    @WithMockMember
    fun `운영자가 사람이 봐야 하는 결제 항목을 조회한다`() {
        every { getBillingReviewsService(DocsFixtures.MEMBER_ID) } returns listOf(review())

        mockMvc.perform(get(REVIEWS_PATH).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.reviews[0].kind").value("ATTEMPT"))
            .andExpect(jsonPath("$.data.reviews[0].id").value(ATTEMPT_ID))
            .andDo(
                document(
                    identifier = "getBillingReviews_Success",
                    resourceDetails = resource(GET_REVIEWS, responseSchema = "BillingReviewListResponse"),
                    requestPreprocessor = preprocessRequest(prettyPrint()),
                    // 경과 초는 벽시계(ApiSliceApplication 의 Clock)로 재서 실행마다 다르다. 계약 예시가 흔들리지 않게 고정값으로 바꾼다
                    responsePreprocessor = preprocessResponse(
                        prettyPrint(),
                        replacePattern(AGE_SECONDS, "\"ageSeconds\" : $AGE_SECONDS_EXAMPLE"),
                    ),
                    snippets = arrayOf(
                        responseFields(*AppResponseDocumentation.successResponseFields(*reviewFields()).toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { getBillingReviewsService(DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 결제 항목 목록은 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        mockMvc.perform(get(REVIEWS_PATH).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(documentError("getBillingReviews_NoResourceFoundException", GET_REVIEWS))

        verify(exactly = 0) { getBillingReviewsService(any()) }
    }

    // ── POST /v1/billing/operator/payments/{paymentId}/refunds ───────────────

    @Test
    @WithMockMember
    fun `운영자가 결제 한 건의 전액 환불을 접수한다`() {
        every { requestOperatorRefundService(refundCommand()) } returns BillingRefundRequested(
            refundId = REFUND_ID,
            paymentAttemptId = ATTEMPT_ID,
            amountKrw = AMOUNT_KRW,
            origin = RefundOrigin.OPERATOR,
            status = RefundStatus.PENDING,
        )

        requestRefund(REFUND_BODY)
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.refundId").value(REFUND_ID))
            .andExpect(jsonPath("$.data.paymentId").value(ATTEMPT_ID))
            .andDo(
                document(
                    identifier = "requestOperatorRefund_Success",
                    resourceDetails = resource(
                        REQUEST_REFUND,
                        requestSchema = "RequestOperatorRefundRequest",
                        responseSchema = "BillingRefundResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(paymentIdParameter()),
                        requestFields(*refundRequestFields()),
                        responseFields(*AppResponseDocumentation.successResponseFields(*refundFields()).toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { requestOperatorRefundService(refundCommand()) }
    }

    @Test
    @WithMockMember
    fun `환불 사유가 비면 서비스를 부르지 않고 잘못된 요청이다`() {
        requestRefund("""{"reason":" ","requestKey":""}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(refundError("requestOperatorRefund_BadRequest"))

        verify(exactly = 0) { requestOperatorRefundService(any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 환불은 본문을 보기 전에 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        requestRefund(REFUND_BODY)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(refundError("requestOperatorRefund_NoResourceFoundException"))

        verify(exactly = 0) { requestOperatorRefundService(any()) }
    }

    @Test
    @WithMockMember
    fun `없는 결제는 환불할 수 없다`() {
        refundFails(BillingPaymentNotFoundException(), 404, "BILLING_PAYMENT_NOT_FOUND")
    }

    @Test
    @WithMockMember
    fun `승인되지 않은 결제는 환불할 수 없다`() {
        refundFails(BillingStateChangedException(), 409, "BILLING_STATE_CHANGED")
    }

    @Test
    @WithMockMember
    fun `같은 구독에 미정산 거래가 있으면 환불을 열지 않는다`() {
        refundFails(BillingInProgressException(), 409, "BILLING_IN_PROGRESS")
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 에 다른 환불 본문이면 충돌이다`() {
        refundFails(BillingRequestKeyConflictException(), 409, "REQUEST_KEY_CONFLICT")
    }

    private fun requestRefund(body: String) = postJson(REFUND_PATH, body, ATTEMPT_ID)

    private fun refundFails(exception: Exception, status: Int, code: String) {
        every { requestOperatorRefundService(any()) } throws exception

        requestRefund(REFUND_BODY)
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(refundError("requestOperatorRefund_${exception.javaClass.simpleName}"))
    }

    private fun refundError(identifier: String) = documentError(
        identifier,
        REQUEST_REFUND,
        requestSchema = "RequestOperatorRefundRequest",
        requestFields = refundRequestFields(),
        parameters = arrayOf(paymentIdParameter()),
    )

    // ── POST /v1/billing/operator/attempts/{attemptId}/resolution ────────────

    @Test
    @WithMockMember
    fun `운영자가 PG 에서 확인한 승인 결과로 승인 시도를 끝낸다`() {
        every { resolveChargeAttemptService(attemptCommand()) } returns
            action(BillingOperatorActionKind.ATTEMPT_APPROVED, BillingReviewKind.ATTEMPT, ATTEMPT_ID)

        resolveAttempt(ATTEMPT_BODY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.action").value("ATTEMPT_APPROVED"))
            .andExpect(jsonPath("$.data.targetId").value(ATTEMPT_ID))
            .andDo(documentResolution("resolveBillingAttempt_Success", RESOLVE_ATTEMPT, "ResolveChargeAttemptRequest"))

        verify(exactly = 1) { resolveChargeAttemptService(attemptCommand()) }
    }

    @Test
    @WithMockMember
    fun `승인 확정에 PG 결제 키가 없으면 서비스를 부르지 않고 잘못된 요청이다`() {
        resolveAttempt("""{"outcome":"APPROVED","reason":"$REASON","requestKey":"$REQUEST_KEY"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.error.details[0].field").value("pgTransactionKeyGiven"))
            .andDo(attemptError("resolveBillingAttempt_BadRequest"))

        verify(exactly = 0) { resolveChargeAttemptService(any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 승인 확정은 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        resolveAttempt(ATTEMPT_BODY)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(attemptError("resolveBillingAttempt_NoResourceFoundException"))

        verify(exactly = 0) { resolveChargeAttemptService(any()) }
    }

    @Test
    @WithMockMember
    fun `없는 승인 시도는 확정할 수 없다`() {
        attemptFails(BillingPaymentNotFoundException(), 404, "BILLING_PAYMENT_NOT_FOUND")
    }

    @Test
    @WithMockMember
    fun `수동 확인 대상이 아니거나 이미 확정된 결과와 다르면 확정할 수 없다`() {
        attemptFails(BillingStateChangedException(), 409, "BILLING_STATE_CHANGED")
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 에 다른 승인 확정이면 충돌이다`() {
        attemptFails(BillingRequestKeyConflictException(), 409, "REQUEST_KEY_CONFLICT")
    }

    private fun resolveAttempt(body: String) = postJson(ATTEMPT_PATH, body, ATTEMPT_ID)

    private fun attemptFails(exception: Exception, status: Int, code: String) {
        every { resolveChargeAttemptService(any()) } throws exception

        resolveAttempt(ATTEMPT_BODY)
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(attemptError("resolveBillingAttempt_${exception.javaClass.simpleName}"))
    }

    private fun attemptError(identifier: String) = documentError(
        identifier,
        RESOLVE_ATTEMPT,
        requestSchema = "ResolveChargeAttemptRequest",
        requestFields = resolutionRequestFields(RESOLVE_ATTEMPT),
        parameters = arrayOf(RESOLVE_ATTEMPT.idParameter()),
    )

    // ── POST /v1/billing/operator/refunds/{refundId}/resolution ──────────────

    @Test
    @WithMockMember
    fun `운영자가 PG 에서 확인한 취소 결과로 환불을 끝낸다`() {
        every { resolveRefundService(refundResolutionCommand()) } returns
            action(BillingOperatorActionKind.REFUND_COMPLETED, BillingReviewKind.REFUND, REFUND_ID)

        resolveRefund(REFUND_RESOLUTION_BODY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.action").value("REFUND_COMPLETED"))
            .andExpect(jsonPath("$.data.targetId").value(REFUND_ID))
            .andDo(documentResolution("resolveBillingRefund_Success", RESOLVE_REFUND, "ResolveRefundRequest"))

        verify(exactly = 1) { resolveRefundService(refundResolutionCommand()) }
    }

    @Test
    @WithMockMember
    fun `취소 확정에 PG 취소 거래 키가 없으면 서비스를 부르지 않고 잘못된 요청이다`() {
        resolveRefund("""{"outcome":"COMPLETED","reason":"$REASON","requestKey":"$REQUEST_KEY"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.error.details[0].field").value("pgTransactionKeyGiven"))
            .andDo(refundResolutionError("resolveBillingRefund_BadRequest"))

        verify(exactly = 0) { resolveRefundService(any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 취소 확정은 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        resolveRefund(REFUND_RESOLUTION_BODY)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(refundResolutionError("resolveBillingRefund_NoResourceFoundException"))

        verify(exactly = 0) { resolveRefundService(any()) }
    }

    @Test
    @WithMockMember
    fun `없는 환불은 확정할 수 없다`() {
        refundResolutionFails(BillingPaymentNotFoundException(), 404, "BILLING_PAYMENT_NOT_FOUND")
    }

    @Test
    @WithMockMember
    fun `수동 확인 대상이 아니거나 이미 확정된 취소 결과와 다르면 확정할 수 없다`() {
        refundResolutionFails(BillingStateChangedException(), 409, "BILLING_STATE_CHANGED")
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 에 다른 취소 확정이면 충돌이다`() {
        refundResolutionFails(BillingRequestKeyConflictException(), 409, "REQUEST_KEY_CONFLICT")
    }

    private fun resolveRefund(body: String) = postJson(REFUND_RESOLUTION_PATH, body, REFUND_ID)

    private fun refundResolutionFails(exception: Exception, status: Int, code: String) {
        every { resolveRefundService(any()) } throws exception

        resolveRefund(REFUND_RESOLUTION_BODY)
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(refundResolutionError("resolveBillingRefund_${exception.javaClass.simpleName}"))
    }

    private fun refundResolutionError(identifier: String) = documentError(
        identifier,
        RESOLVE_REFUND,
        requestSchema = "ResolveRefundRequest",
        requestFields = resolutionRequestFields(RESOLVE_REFUND),
        parameters = arrayOf(RESOLVE_REFUND.idParameter()),
    )

    // ── POST /v1/billing/operator/reviews/{kind}/{id}/acknowledgement ────────

    @Test
    @WithMockMember
    fun `운영자가 격리 거래를 확인함으로 표시한다`() {
        every { acknowledgeBillingReviewService(acknowledgeCommand()) } returns
            action(BillingOperatorActionKind.ACKNOWLEDGE, BillingReviewKind.REMOTE_TRANSACTION, TRANSACTION_ID)

        acknowledge(ACKNOWLEDGE_BODY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.action").value("ACKNOWLEDGE"))
            .andExpect(jsonPath("$.data.targetKind").value("REMOTE_TRANSACTION"))
            .andDo(
                document(
                    identifier = "acknowledgeBillingReview_Success",
                    resourceDetails = resource(
                        ACKNOWLEDGE,
                        requestSchema = "AcknowledgeBillingReviewRequest",
                        responseSchema = "BillingOperatorActionResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(*acknowledgeParameters()),
                        requestFields(*acknowledgeRequestFields()),
                        responseFields(*AppResponseDocumentation.successResponseFields(*actionFields()).toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 1) { acknowledgeBillingReviewService(acknowledgeCommand()) }
    }

    @Test
    @WithMockMember
    fun `확인 사유가 비면 서비스를 부르지 않고 잘못된 요청이다`() {
        acknowledge("""{"reason":"","requestKey":"$REQUEST_KEY"}""")
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(acknowledgeError("acknowledgeBillingReview_BadRequest"))

        verify(exactly = 0) { acknowledgeBillingReviewService(any()) }
    }

    @Test
    @WithMockMember
    fun `운영자가 아니면 확인함은 없는 경로와 같은 404 다`() {
        every { operators.isOperator(DocsFixtures.MEMBER_ID) } returns false

        acknowledge(ACKNOWLEDGE_BODY)
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("NOT_FOUND"))
            .andDo(acknowledgeError("acknowledgeBillingReview_NoResourceFoundException"))

        verify(exactly = 0) { acknowledgeBillingReviewService(any()) }
    }

    @Test
    @WithMockMember
    fun `대기 중이 아니거나 승인·환불 항목이면 확인함으로 끝낼 수 없다`() {
        every { acknowledgeBillingReviewService(any()) } throws BillingStateChangedException()

        acknowledge(ACKNOWLEDGE_BODY)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("BILLING_STATE_CHANGED"))
            .andDo(acknowledgeError("acknowledgeBillingReview_BillingStateChangedException"))
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 에 다른 확인함이면 충돌이다`() {
        every { acknowledgeBillingReviewService(any()) } throws BillingRequestKeyConflictException()

        acknowledge(ACKNOWLEDGE_BODY)
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("REQUEST_KEY_CONFLICT"))
            .andDo(acknowledgeError("acknowledgeBillingReview_BillingRequestKeyConflictException"))
    }

    private fun acknowledge(body: String) = postJson(ACKNOWLEDGE_PATH, body, "REMOTE_TRANSACTION", TRANSACTION_ID)

    private fun acknowledgeError(identifier: String) = documentError(
        identifier,
        ACKNOWLEDGE,
        requestSchema = "AcknowledgeBillingReviewRequest",
        requestFields = acknowledgeRequestFields(),
        parameters = acknowledgeParameters(),
    )

    private fun acknowledgeParameters(): Array<ParameterDescriptor> = arrayOf(
        parameterWithName("kind")
            .description("항목 종류. REMOTE_TRANSACTION·KEY_DELETION 만 확인함으로 끝난다(ATTEMPT·REFUND 는 409)")
            .docsParameter(example = "REMOTE_TRANSACTION", enumValues = names<BillingReviewKind>()),
        tsidParameter("id", "항목 식별자. 목록의 id", TRANSACTION_ID),
    )

    // ── 공통 ────────────────────────────────────────────────────────────────

    private fun postJson(path: String, body: String, vararg variables: Any): ResultActions = mockMvc.perform(
        post(path, *variables)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun documentResolution(identifier: String, operation: Operation, requestSchema: String) = document(
        identifier = identifier,
        resourceDetails = resource(
            operation,
            requestSchema = requestSchema,
            responseSchema = "BillingOperatorActionResponse",
        ),
        snippets = arrayOf(
            pathParameters(operation.idParameter()),
            requestFields(*resolutionRequestFields(operation)),
            responseFields(*AppResponseDocumentation.successResponseFields(*actionFields()).toTypedArray()),
        ),
    )

    private fun documentError(
        identifier: String,
        operation: Operation,
        requestSchema: String? = null,
        requestFields: Array<FieldDescriptor> = emptyArray(),
        parameters: Array<ParameterDescriptor> = emptyArray(),
    ) = document(
        identifier = identifier,
        resourceDetails = resource(operation, requestSchema = requestSchema, responseSchema = "AppErrorResponse"),
        snippets = listOfNotNull<Snippet>(
            parameters.takeIf { it.isNotEmpty() }?.let { pathParameters(*it) },
            requestFields.takeIf { it.isNotEmpty() }?.let { requestFields(*it) },
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ).toTypedArray(),
    )

    /** [idName]·[idDescription] 은 확정 명령의 경로 변수, [outcomes]·[outcomeDescription] 은 본문 outcome 이다. */
    private data class Operation(
        val summary: String,
        val description: String,
        val idName: String = "",
        val idDescription: String = "",
        val idExample: String = "",
        val outcomes: List<String> = emptyList(),
        val outcomeDescription: String = "",
        val pgKeyDescription: String = "",
    ) {
        fun idParameter() = tsidParameter(idName, idDescription, idExample)
    }

    private fun resource(operation: Operation, requestSchema: String? = null, responseSchema: String) =
        resourceDetails()
            .tag("Billing")
            .summary(operation.summary)
            .description(operation.description)
            .responseSchema(Schema(responseSchema))
            .apply { requestSchema?.let { requestSchema(Schema(it)) } }

    private fun paymentIdParameter() = tsidParameter("paymentId", "환불할 결제(승인 시도)의 13자리 TSID", ATTEMPT_ID)

    private fun reasonField(maxLength: Int, description: String) = fieldWithPath("reason").description(description)
        .docsField(JsonFieldType.STRING, example = REASON, minLength = 1, maxLength = maxLength)

    private fun requestKeyField() = fieldWithPath("requestKey")
        .description("명령마다 새로 만드는 키. 같은 키·같은 본문 재전송은 같은 응답이고 효과는 한 번, 같은 키·다른 본문은 409 REQUEST_KEY_CONFLICT")
        .docsField(
            JsonFieldType.STRING,
            example = REQUEST_KEY,
            minLength = 1,
            maxLength = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH,
        )

    private fun refundRequestFields(): Array<FieldDescriptor> = arrayOf(
        reasonField(Refund.MAX_REASON_NOTE_LENGTH, "환불 사유. 문의 내용을 요약한 자유 글이고 PG 로 보내지 않는다"),
        requestKeyField(),
    )

    private fun resolutionRequestFields(operation: Operation): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("outcome").description(operation.outcomeDescription)
            .docsField(JsonFieldType.STRING, example = operation.outcomes.first(), enumValues = operation.outcomes),
        fieldWithPath("pgTransactionKey").description(operation.pgKeyDescription)
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                nullable = true,
                example = PG_TRANSACTION_KEY,
                maxLength = MAX_PG_KEY_LENGTH,
            ),
        reasonField(BillingOperatorAction.MAX_REASON_LENGTH, "운영자가 판단한 근거(PG 화면에서 무엇을 봤는지). 감사 기록에 남는다"),
        requestKeyField(),
    )

    private fun acknowledgeRequestFields(): Array<FieldDescriptor> = arrayOf(
        reasonField(BillingOperatorAction.MAX_REASON_LENGTH, "확인한 근거. 감사 기록에 남는다"),
        requestKeyField(),
    )

    private fun reviewFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("data.reviews").description("수동 확인을 기다리는 항목. 확인했거나 결과를 정한 항목은 빠진다")
            .docsField(JsonFieldType.ARRAY),
        fieldWithPath("data.reviews[].kind")
            .description(
                "ATTEMPT 수동 확인이 선 승인 시도, REFUND 수동 확인이 선 환불, REMOTE_TRANSACTION 대사에서 격리된 원격 거래, " +
                    "KEY_DELETION 삭제 한도를 넘긴 빌링키 삭제",
            )
            .docsField(JsonFieldType.STRING, example = "ATTEMPT", enumValues = names<BillingReviewKind>()),
        tsidField("data.reviews[].id", "항목 식별자(승인 시도·환불·원격 거래·결제 수단). 확정·확인함 경로의 id", ATTEMPT_ID),
        tsidField(
            "data.reviews[].workspaceId",
            "워크스페이스. 구독에 묶이지 않은 원격 거래면 null",
            DocsFixtures.WORKSPACE_ID,
            nullable = true,
        ),
        tsidField("data.reviews[].subscriptionId", "구독. 묶이지 않은 원격 거래면 null", SUBSCRIPTION_ID, nullable = true),
        fieldWithPath("data.reviews[].orderId").description("PG 주문번호. 키 삭제면 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = ORDER_ID),
        fieldWithPath("data.reviews[].amountKrw").description("금액(원). 키 삭제면 null")
            .docsField(JsonFieldType.NUMBER, nullable = true, example = AMOUNT_KRW, format = "int64"),
        fieldWithPath("data.reviews[].status").description("그 항목의 지금 상태(종류마다 그 표의 상태 값)")
            .docsField(JsonFieldType.STRING, example = "UNKNOWN"),
        fieldWithPath("data.reviews[].reason").description("오류 코드·격리 사유·실패 코드. 없으면 null")
            .docsField(JsonFieldType.STRING, nullable = true, example = "PG_RESULT_UNKNOWN"),
        instantField("data.reviews[].createdAt", "항목이 만들어진 시각"),
        fieldWithPath("data.reviews[].ageSeconds").description("만들어진 뒤 지난 초")
            .docsField(JsonFieldType.NUMBER, example = AGE_SECONDS_EXAMPLE, format = "int64"),
    )

    private fun refundFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.refundId", "환불 식별자", REFUND_ID),
        tsidField("data.paymentId", "환불 대상 결제(승인 시도)", ATTEMPT_ID),
        fieldWithPath("data.amountKrw").description("환불 금액(원). 결제 전액")
            .docsField(JsonFieldType.NUMBER, example = AMOUNT_KRW, format = "int64"),
        fieldWithPath("data.origin").description("환불 출처. 운영자 환불은 OPERATOR")
            .docsField(JsonFieldType.STRING, example = "OPERATOR", enumValues = names<RefundOrigin>()),
        fieldWithPath("data.status").description("환불 상태. 접수 직후는 PENDING 이고 취소는 서버 worker 가 PG 에 보낸다")
            .docsField(JsonFieldType.STRING, example = "PENDING", enumValues = names<RefundStatus>()),
    )

    private fun actionFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.actionId", "운영 명령 감사 기록 식별자", ACTION_ID),
        fieldWithPath("data.action").description("남긴 명령. 결과가 이름에 들어 있다")
            .docsField(JsonFieldType.STRING, example = "ACKNOWLEDGE", enumValues = names<BillingOperatorActionKind>()),
        fieldWithPath("data.targetKind").description("대상 항목 종류")
            .docsField(JsonFieldType.STRING, example = "REMOTE_TRANSACTION", enumValues = names<BillingReviewKind>()),
        tsidField("data.targetId", "대상 항목 식별자", TRANSACTION_ID),
        tsidField("data.workspaceId", "대상의 워크스페이스. 구독에 묶이지 않은 대상이면 null", DocsFixtures.WORKSPACE_ID, nullable = true),
        instantField("data.createdAt", "기록 시각. 같은 requestKey 재전송이면 처음 기록의 시각"),
    )

    private fun review() = BillingReview(
        kind = BillingReviewKind.ATTEMPT,
        id = ATTEMPT_ID,
        workspaceId = DocsFixtures.WORKSPACE_ID,
        subscriptionId = SUBSCRIPTION_ID,
        orderId = ORDER_ID,
        amountKrw = AMOUNT_KRW,
        status = "UNKNOWN",
        reason = "PG_RESULT_UNKNOWN",
        createdAt = DocsFixtures.OCCURRED_AT,
    )

    private fun action(kind: BillingOperatorActionKind, targetKind: BillingReviewKind, targetId: String) =
        BillingOperatorAction(
            operatorUserId = DocsFixtures.MEMBER_ID,
            action = kind,
            targetKind = targetKind,
            targetId = targetId,
            workspaceId = DocsFixtures.WORKSPACE_ID,
            subscriptionId = SUBSCRIPTION_ID,
            reason = REASON,
            pgTransactionKey = null,
            requestKey = REQUEST_KEY,
            id = ACTION_ID,
            createdAt = DocsFixtures.OCCURRED_AT,
        )

    private fun refundCommand() = RequestOperatorRefundCommand(DocsFixtures.MEMBER_ID, ATTEMPT_ID, REASON, REQUEST_KEY)

    private fun attemptCommand() = ResolveChargeAttemptCommand(
        DocsFixtures.MEMBER_ID,
        ATTEMPT_ID,
        ChargeResolution.APPROVED,
        PG_TRANSACTION_KEY,
        REASON,
        REQUEST_KEY,
    )

    private fun refundResolutionCommand() = ResolveRefundCommand(
        DocsFixtures.MEMBER_ID,
        REFUND_ID,
        RefundResolution.COMPLETED,
        PG_TRANSACTION_KEY,
        REASON,
        REQUEST_KEY,
    )

    private fun acknowledgeCommand() = AcknowledgeBillingReviewCommand(
        DocsFixtures.MEMBER_ID,
        BillingReviewKind.REMOTE_TRANSACTION,
        TRANSACTION_ID,
        REASON,
        REQUEST_KEY,
    )

    private inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }

    private companion object {
        const val REVIEWS_PATH = "/v1/billing/operator/reviews"
        const val REFUND_PATH = "/v1/billing/operator/payments/{paymentId}/refunds"
        const val ATTEMPT_PATH = "/v1/billing/operator/attempts/{attemptId}/resolution"
        const val REFUND_RESOLUTION_PATH = "/v1/billing/operator/refunds/{refundId}/resolution"
        const val ACKNOWLEDGE_PATH = "/v1/billing/operator/reviews/{kind}/{id}/acknowledgement"

        const val ATTEMPT_ID = "0HZX2K7M9Q4B3"
        const val REFUND_ID = "0HZX2K7M9Q4B6"
        const val SUBSCRIPTION_ID = "0HZX2K7M9Q4B7"
        const val TRANSACTION_ID = "0HZX2K7M9Q4B8"
        const val ACTION_ID = "0HZX2K7M9Q4B9"
        const val ORDER_ID = "ORDER-0HZX2K7M9Q4B3"
        const val AMOUNT_KRW = 24_900L
        const val PG_TRANSACTION_KEY = "nicepay_tid_0001"
        const val REASON = "PG 관리자 화면에서 확인"
        const val REQUEST_KEY = "7f1c2a9e-3b4d-4c5e-8f60-1a2b3c4d5e6f"

        /** `ResolveChargeAttemptRequest`·`ResolveRefundRequest` 의 PG 키 상한(DTO 의 private 상수와 같다). */
        const val MAX_PG_KEY_LENGTH = 200
        const val AGE_SECONDS_EXAMPLE = 3600L
        val AGE_SECONDS: Pattern = Pattern.compile("\"ageSeconds\"\\s*:\\s*\\d+")

        const val REFUND_BODY = """{"reason":"$REASON","requestKey":"$REQUEST_KEY"}"""
        const val ATTEMPT_BODY =
            """{"outcome":"APPROVED","pgTransactionKey":"$PG_TRANSACTION_KEY",""" +
                """"reason":"$REASON","requestKey":"$REQUEST_KEY"}"""
        const val REFUND_RESOLUTION_BODY =
            """{"outcome":"COMPLETED","pgTransactionKey":"$PG_TRANSACTION_KEY",""" +
                """"reason":"$REASON","requestKey":"$REQUEST_KEY"}"""
        const val ACKNOWLEDGE_BODY = """{"reason":"$REASON","requestKey":"$REQUEST_KEY"}"""

        private const val NOT_OPERATOR =
            "로그인 사용자의 이메일이 운영자 목록(operator.emails)에 없으면 본문 검증보다 먼저 이 서버에 없는 경로와 같은 404(NOT_FOUND)다."

        val GET_REVIEWS = Operation(
            "결제 수동 확인 목록(운영자)",
            "사람이 봐야 하는 결제 항목(수동 확인이 선 승인·환불, 격리된 원격 거래, 삭제 한도를 넘긴 빌링키 삭제)을 준다. " +
                "결제 감시의 수동 확인 대기 건수와 같은 조건이다. 빌링키·카드·이메일은 싣지 않는다. $NOT_OPERATOR",
        )
        val REQUEST_REFUND = Operation(
            "결제 전액 환불 접수(운영자)",
            "문의를 받은 운영자가 결제 한 건을 전액 환불한다. 환불 조건 검사는 없고 PG 를 부르지 않는다 — 환불 의도를 기록하고(202) " +
                "지금 유료 기간의 결제면 다음 갱신을 멈추며, 취소는 서버 worker 가 보낸다. 이미 진행 중이거나 끝난 환불이 있으면 그 환불을 돌려준다. " +
                "없는 결제는 404 BILLING_PAYMENT_NOT_FOUND, 승인되지 않은(결과 불명 포함) 결제는 409 BILLING_STATE_CHANGED, " +
                "같은 구독에 미정산 거래가 있으면 409 BILLING_IN_PROGRESS. $NOT_OPERATOR",
        )
        val RESOLVE_ATTEMPT = Operation(
            "승인 시도 확정(운영자)",
            "수동 확인이 섰거나 결과 불명인 승인 시도를 운영자가 PG 화면에서 확인한 결과로 끝낸다. PG 를 부르지 않는다. " +
                "확정 전 시도는 PG 확정과 같은 길로 반영하고(승인이면 권한 지급 또는 보상 환불, 미승인이면 확정 거절), " +
                "이미 확정된 시도는 말한 결과가 그 확정과 같을 때만 수동 확인을 내린다. " +
                "없는 시도는 404 BILLING_PAYMENT_NOT_FOUND, 대상이 아니거나 결과가 어긋나면 409 BILLING_STATE_CHANGED. $NOT_OPERATOR",
            idName = "attemptId",
            idDescription = "확정할 승인 시도의 13자리 TSID(목록의 ATTEMPT id)",
            idExample = ATTEMPT_ID,
            outcomes = listOf(ChargeResolution.APPROVED.name, ChargeResolution.NOT_APPROVED.name),
            outcomeDescription = "PG 에서 확인한 승인 결과. APPROVED 승인됨, NOT_APPROVED 승인되지 않음",
            pgKeyDescription = "PG 결제 키. APPROVED 면 필수(없으면 400), NOT_APPROVED 면 무시한다",
        )
        val RESOLVE_REFUND = Operation(
            "환불 확정(운영자)",
            "수동 확인이 섰거나 결과 불명인 환불을 운영자가 PG 화면에서 확인한 취소 결과로 끝낸다. PG 를 부르지 않는다. " +
                "확정 전 환불은 PG 확정과 같은 길로 반영하고, 이미 확정된 환불은 말한 결과가 그 확정과 같을 때만 수동 확인을 내린다. " +
                "없는 환불은 404 BILLING_PAYMENT_NOT_FOUND, 대상이 아니거나 결과가 어긋나면 409 BILLING_STATE_CHANGED. $NOT_OPERATOR",
            idName = "refundId",
            idDescription = "확정할 환불의 13자리 TSID(목록의 REFUND id)",
            idExample = REFUND_ID,
            outcomes = listOf(RefundResolution.COMPLETED.name, RefundResolution.NOT_COMPLETED.name),
            outcomeDescription = "PG 에서 확인한 취소 결과. COMPLETED 취소됨, NOT_COMPLETED 취소되지 않음",
            pgKeyDescription = "PG 취소 거래 키. COMPLETED 면 필수(없으면 400), NOT_COMPLETED 면 무시한다",
        )
        val ACKNOWLEDGE = Operation(
            "결제 항목 확인함(운영자)",
            "격리된 원격 거래·키 삭제 수동 확인을 사람이 봤다고 감사 한 줄만 남긴다. 상태는 바꾸지 않고, 그 줄이 곧 확인 표시라 목록과 감시 건수에서 빠진다. " +
                "승인·환불(ATTEMPT·REFUND)은 확정 명령으로만 끝나 409 BILLING_STATE_CHANGED, " +
                "대기 중이 아닌 항목도 409 BILLING_STATE_CHANGED. " +
                NOT_OPERATOR,
        )
    }
}
