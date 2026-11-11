package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.CancelBillingSubscriptionService
import com.heymoa.billing.application.DeleteBillingPaymentMethodService
import com.heymoa.billing.application.GetBillingPaymentService
import com.heymoa.billing.application.GetMyBillingPaymentsService
import com.heymoa.billing.application.RequestBillingRefundService
import com.heymoa.billing.application.ResumeBillingSubscriptionService
import com.heymoa.billing.application.dto.BillingPaymentDetail
import com.heymoa.billing.application.dto.BillingRefundRequested
import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.DeleteBillingPaymentMethodCommand
import com.heymoa.billing.application.dto.RequestBillingRefundCommand
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingMethodInUseException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingRefundNotAllowedException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.shared.domain.BaseException
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.just
import io.mockk.runs
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.delete
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.post
import org.springframework.restdocs.payload.FieldDescriptor
import org.springframework.restdocs.payload.JsonFieldType
import org.springframework.restdocs.payload.PayloadDocumentation.fieldWithPath
import org.springframework.restdocs.payload.PayloadDocumentation.requestFields
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.pathParameters
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

/** 구매 이후의 구독 관리(APP-1559). 서비스는 목이고 계약 스니펫을 만든다. */
class BillingSubscriptionControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var cancelBillingSubscriptionService: CancelBillingSubscriptionService

    @Autowired
    private lateinit var resumeBillingSubscriptionService: ResumeBillingSubscriptionService

    @Autowired
    private lateinit var requestBillingRefundService: RequestBillingRefundService

    @Autowired
    private lateinit var getBillingPaymentService: GetBillingPaymentService

    @Autowired
    private lateinit var getMyBillingPaymentsService: GetMyBillingPaymentsService

    @Autowired
    private lateinit var deleteBillingPaymentMethodService: DeleteBillingPaymentMethodService

    // ── 해지 예약·재개 ─────────────────────────────────────────────────────

    @Test
    @WithMockMember
    fun `다음 결제를 해지 예약한다`() {
        every { cancelBillingSubscriptionService(changeCommand()) } returns state(cancelAtPeriodEnd = true)

        change(CANCEL_PATH)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.cancelAtPeriodEnd").value(true))
            .andDo(changeDocument("cancelBillingSubscription_Success", CANCEL, success = true))

        verify(exactly = 1) { cancelBillingSubscriptionService(changeCommand()) }
    }

    @Test
    @WithMockMember
    fun `해지 예약 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post(CANCEL_PATH, DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"requestKey":"","expectedVersion":-1}"""),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(changeDocument("cancelBillingSubscription_BadRequest", CANCEL, success = false))

        verify(exactly = 0) { cancelBillingSubscriptionService(any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 해지를 예약할 수 없다`() {
        changeFails(CANCEL_PATH, CANCEL, "cancelBillingSubscription", WorkspaceAccessDeniedException(), 403)
    }

    @Test
    @WithMockMember
    fun `화면이 본 구독 버전이 바뀌었으면 해지 예약을 다시 확인시킨다`() {
        changeFails(CANCEL_PATH, CANCEL, "cancelBillingSubscription", BillingStateChangedException(), 409)
    }

    @Test
    @WithMockMember
    fun `구독 처리가 진행 중이면 해지 예약을 받지 않는다`() {
        changeFails(CANCEL_PATH, CANCEL, "cancelBillingSubscription", BillingInProgressException(), 409)
    }

    @Test
    @WithMockMember
    fun `해지 예약의 같은 requestKey 에 다른 본문이면 충돌이다`() {
        changeFails(CANCEL_PATH, CANCEL, "cancelBillingSubscription", BillingRequestKeyConflictException(), 409)
    }

    @Test
    @WithMockMember
    fun `기간 안에 해지 예약을 풀어 갱신을 재개한다`() {
        every { resumeBillingSubscriptionService(changeCommand()) } returns state(cancelAtPeriodEnd = false)

        change(RESUME_PATH)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.cancelAtPeriodEnd").value(false))
            .andDo(changeDocument("resumeBillingSubscription_Success", RESUME, success = true))
    }

    @Test
    @WithMockMember
    fun `수단의 결제자가 아니면 재개할 수 없다`() {
        changeFails(RESUME_PATH, RESUME, "resumeBillingSubscription", WorkspaceAccessDeniedException(), 403)
    }

    @Test
    @WithMockMember
    fun `기간이 끝났거나 버전이 바뀌었으면 재개를 다시 확인시킨다`() {
        changeFails(RESUME_PATH, RESUME, "resumeBillingSubscription", BillingStateChangedException(), 409)
    }

    // ── 환불 ───────────────────────────────────────────────────────────────

    @Test
    @WithMockMember
    fun `지금 유료 기간의 결제를 전액 환불해 달라고 요청한다`() {
        every { requestBillingRefundService(refundCommand()) } returns
            BillingRefundRequested(REFUND_ID, PAYMENT_ID, 9_900, RefundOrigin.USER, RefundStatus.PENDING)

        refund()
            .andExpect(status().isAccepted)
            .andExpect(jsonPath("$.data.status").value("PENDING"))
            .andDo(
                document(
                    identifier = "requestBillingRefund_Success",
                    resourceDetails = resource(REFUND, "RequestBillingRefundRequest", "BillingRefundResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), paymentIdParameter()),
                        requestFields(*refundRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                tsidField("data.refundId", "환불 식별자", REFUND_ID),
                                tsidField("data.paymentId", "환불할 결제(승인 시도) 식별자", PAYMENT_ID),
                                fieldWithPath("data.amountKrw").description("환불 금액(원). 원 결제 금액 전액")
                                    .docsField(JsonFieldType.NUMBER, example = 9_900, format = "int64"),
                                fieldWithPath("data.origin").description("환불 출처. 사용자 요청은 USER")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "USER",
                                        enumValues = names<RefundOrigin>(),
                                    ),
                                fieldWithPath("data.status").description("환불 상태. 취소는 서버 tick 이 하고 결제 상세로 다시 읽는다")
                                    .docsField(
                                        JsonFieldType.STRING,
                                        example = "PENDING",
                                        enumValues = names<RefundStatus>(),
                                    ),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `환불 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post(REFUND_PATH, DocsFixtures.WORKSPACE_ID, PAYMENT_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content("""{"requestKey":"","amountKrw":0,"expectedVersion":-1}"""),
        )
            .andExpect(status().isBadRequest)
            .andDo(refundError("requestBillingRefund_BadRequest"))

        verify(exactly = 0) { requestBillingRefundService(any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 환불을 요청할 수 없다`() {
        refundFails(WorkspaceAccessDeniedException(), 403)
    }

    @Test
    @WithMockMember
    fun `최신 청구나 금액·버전이 화면이 본 것과 다르면 환불을 다시 확인시킨다`() {
        refundFails(BillingStateChangedException(), 409)
    }

    @Test
    @WithMockMember
    fun `환불 조건 밖의 결제는 환불하지 않는다`() {
        refundFails(BillingRefundNotAllowedException(), 409)
    }

    @Test
    @WithMockMember
    fun `구독 처리가 진행 중이면 환불을 받지 않는다`() {
        refundFails(BillingInProgressException(), 409)
    }

    // ── 결제 상세·내 결제 내역 ──────────────────────────────────────────────

    @Test
    @WithMockMember
    fun `공간 결제 상세를 조회한다`() {
        every { getBillingPaymentService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, PAYMENT_ID) } returns
            payment()

        mockMvc.perform(get(PAYMENT_PATH, DocsFixtures.WORKSPACE_ID, PAYMENT_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.paymentId").value(PAYMENT_ID))
            .andDo(
                document(
                    identifier = "getBillingPayment_Success",
                    resourceDetails = resource(GET_PAYMENT, null, "BillingPaymentResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), paymentIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*paymentFields("data.")).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 공간의 결제는 찾을 수 없다`() {
        paymentFails(WorkspaceNotFoundException(), 404)
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 공간 결제 상세를 볼 수 없다`() {
        paymentFails(WorkspaceAccessDeniedException(), 403)
    }

    @Test
    @WithMockMember
    fun `이 공간의 결제가 아니면 찾을 수 없다`() {
        paymentFails(BillingPaymentNotFoundException(), 404)
    }

    @Test
    @WithMockMember
    fun `내가 결제한 내역을 조회한다`() {
        every { getMyBillingPaymentsService(DocsFixtures.MEMBER_ID) } returns listOf(payment())

        mockMvc.perform(get(MY_PAYMENTS_PATH).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.payments[0].paymentId").value(PAYMENT_ID))
            .andDo(
                document(
                    identifier = "getMyBillingPayments_Success",
                    resourceDetails = resource(MY_PAYMENTS, null, "MyBillingPaymentsResponse"),
                    snippets = arrayOf(
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.payments").description("내가 결제자인 결제. 최신순, 최대 100건")
                                    .docsField(JsonFieldType.ARRAY),
                                *paymentFields("data.payments[]."),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    // ── 결제 수단 삭제 ─────────────────────────────────────────────────────

    @Test
    @WithMockMember
    fun `구독이 없거나 해지 예약 중인 공간의 카드를 삭제한다`() {
        val command = DeleteBillingPaymentMethodCommand(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, METHOD_ID)
        every { deleteBillingPaymentMethodService(command) } just runs

        mockMvc.perform(delete(METHOD_PATH, DocsFixtures.WORKSPACE_ID, METHOD_ID))
            .andExpect(status().isNoContent)
            .andDo(
                document(
                    identifier = "deleteBillingPaymentMethod_Success",
                    resourceDetails = resourceDetails().tag("Billing").summary(DELETE_METHOD.summary)
                        .description(DELETE_METHOD.description),
                    snippets = arrayOf(pathParameters(workspaceIdParameter(), methodIdParameter())),
                ),
            )

        verify(exactly = 1) { deleteBillingPaymentMethodService(command) }
    }

    @Test
    @WithMockMember
    fun `살아 있는 구독의 카드는 삭제할 수 없다`() {
        methodFails(BillingMethodInUseException(), 409)
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 카드를 삭제할 수 없다`() {
        methodFails(WorkspaceAccessDeniedException(), 403)
    }

    // ── 공통 ────────────────────────────────────────────────────────────────

    private fun changeCommand() =
        ChangeBillingSubscriptionCommand(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, REQUEST_KEY, 3)

    private fun refundCommand() = RequestBillingRefundCommand(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        userId = DocsFixtures.MEMBER_ID,
        requestKey = REQUEST_KEY,
        paymentAttemptId = PAYMENT_ID,
        amountKrw = 9_900,
        expectedVersion = 3,
    )

    private fun state(cancelAtPeriodEnd: Boolean) =
        BillingSubscriptionState(SUBSCRIPTION_ID, SubscriptionStatus.ACTIVE, cancelAtPeriodEnd, PERIOD, 4)

    private fun payment() = BillingPaymentDetail(
        paymentId = PAYMENT_ID,
        workspaceId = DocsFixtures.WORKSPACE_ID,
        workspaceName = "결제팀",
        cycleId = CYCLE_ID,
        kind = CycleKind.RENEWAL,
        cycleStatus = CycleStatus.PAID,
        attemptNumber = 1,
        status = AttemptStatus.SUCCEEDED,
        amountKrw = 9_900,
        currency = "KRW",
        period = PERIOD,
        completedAt = DocsFixtures.OCCURRED_AT,
        errorCode = null,
        maskedCard = MaskedCard("11", "1234****5678", "CREDIT"),
        payerIsMe = true,
        refundStatus = null,
        refundOrigin = null,
    )

    private fun change(path: String): ResultActions = mockMvc.perform(
        post(path, DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content("""{"requestKey":"$REQUEST_KEY","expectedVersion":3}"""),
    )

    private fun changeFails(path: String, operation: Operation, operationId: String, e: BaseException, status: Int) {
        if (path == CANCEL_PATH) {
            every { cancelBillingSubscriptionService(any()) } throws e
        } else {
            every { resumeBillingSubscriptionService(any()) } throws e
        }
        change(path)
            .andExpect(status().`is`(status))
            .andDo(changeDocument("${operationId}_${e.javaClass.simpleName}", operation, success = false))
    }

    private fun changeDocument(identifier: String, operation: Operation, success: Boolean) = document(
        identifier = identifier,
        resourceDetails = resource(
            operation,
            "ChangeBillingSubscriptionRequest",
            if (success) "BillingSubscriptionStateResponse" else "AppErrorResponse",
        ),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter()),
            requestFields(
                fieldWithPath("requestKey").description("명령마다 화면이 새로 만드는 키. 같은 키 재전송은 다시 적용하지 않고 지금 상태를 돌려준다")
                    .docsField(JsonFieldType.STRING, example = REQUEST_KEY, minLength = 1, maxLength = 100),
                fieldWithPath(
                    "expectedVersion",
                ).description("화면이 본 구독 버전(`detail.subscriptionVersion`). 다르면 409 BILLING_STATE_CHANGED")
                    .docsField(JsonFieldType.NUMBER, example = 3, format = "int64", minimum = 0),
            ),
            if (success) {
                responseFields(*AppResponseDocumentation.successResponseFields(*stateFields()).toTypedArray())
            } else {
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray())
            },
        ),
    )

    private fun stateFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.subscriptionId", "구독 식별자", SUBSCRIPTION_ID),
        fieldWithPath("data.status").description("구독 상태")
            .docsField(JsonFieldType.STRING, example = "ACTIVE", enumValues = names<SubscriptionStatus>()),
        fieldWithPath("data.cancelAtPeriodEnd").description("기간 끝에 갱신하지 않고 끝나는가(해지 예약)")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("data.currentPeriod").description("지금 유료 기간. 이용 종료 시각은 end")
            .docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("data.currentPeriod.start").description("기간 시작(포함)")
            .docsField(JsonFieldType.STRING, format = "date-time", example = PERIOD.start.toString()),
        fieldWithPath("data.currentPeriod.end").description("기간 끝(미포함)")
            .docsField(JsonFieldType.STRING, format = "date-time", example = PERIOD.end.toString()),
        fieldWithPath("data.subscriptionVersion").description("바뀐 뒤의 구독 버전. 다음 명령의 expectedVersion")
            .docsField(JsonFieldType.NUMBER, example = 4, format = "int64"),
    )

    private fun refund(): ResultActions = mockMvc.perform(
        post(REFUND_PATH, DocsFixtures.WORKSPACE_ID, PAYMENT_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content("""{"requestKey":"$REQUEST_KEY","amountKrw":9900,"expectedVersion":3}"""),
    )

    private fun refundFails(e: BaseException, status: Int) {
        every { requestBillingRefundService(any()) } throws e
        refund()
            .andExpect(status().`is`(status))
            .andDo(refundError("requestBillingRefund_${e.javaClass.simpleName}"))
    }

    private fun refundError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource(REFUND, "RequestBillingRefundRequest", "AppErrorResponse"),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), paymentIdParameter()),
            requestFields(*refundRequestFields()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun refundRequestFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("requestKey").description("명령마다 화면이 새로 만드는 키. 같은 키·같은 본문은 같은 환불을 돌려준다")
            .docsField(JsonFieldType.STRING, example = REQUEST_KEY, minLength = 1, maxLength = 100),
        fieldWithPath("amountKrw").description("화면이 본 결제 금액(원). 다르면 409 BILLING_STATE_CHANGED")
            .docsField(JsonFieldType.NUMBER, example = 9_900, format = "int64", minimum = 1),
        fieldWithPath("expectedVersion").description("화면이 본 구독 버전(`detail.subscriptionVersion`)")
            .docsField(JsonFieldType.NUMBER, example = 3, format = "int64", minimum = 0),
    )

    private fun paymentFails(e: BaseException, status: Int) {
        every { getBillingPaymentService(any(), any(), any()) } throws e
        mockMvc.perform(get(PAYMENT_PATH, DocsFixtures.WORKSPACE_ID, PAYMENT_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().`is`(status))
            .andDo(
                documentError(
                    "getBillingPayment_${e.javaClass.simpleName}",
                    GET_PAYMENT,
                    workspaceIdParameter(),
                    paymentIdParameter(),
                ),
            )
    }

    private fun methodFails(e: BaseException, status: Int) {
        every { deleteBillingPaymentMethodService(any()) } throws e
        mockMvc.perform(delete(METHOD_PATH, DocsFixtures.WORKSPACE_ID, METHOD_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().`is`(status))
            .andDo(
                documentError(
                    "deleteBillingPaymentMethod_${e.javaClass.simpleName}",
                    DELETE_METHOD,
                    workspaceIdParameter(),
                    methodIdParameter(),
                ),
            )
    }

    private fun paymentFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        tsidField("${prefix}paymentId", "결제(승인 시도) 식별자", PAYMENT_ID),
        tsidField("${prefix}workspaceId", "결제한 공간 식별자. 지운 공간일 수 있다", DocsFixtures.WORKSPACE_ID),
        fieldWithPath("${prefix}workspaceName").description("결제 때의 공간 이름(스냅샷)")
            .docsField(JsonFieldType.STRING, example = "결제팀"),
        tsidField("${prefix}cycleId", "청구 회차 식별자", CYCLE_ID),
        fieldWithPath("${prefix}kind").description("PURCHASE 첫 구매·재구매, RENEWAL 월 갱신")
            .docsField(JsonFieldType.STRING, example = "RENEWAL", enumValues = names<CycleKind>()),
        fieldWithPath("${prefix}cycleStatus").description("청구 회차 상태")
            .docsField(JsonFieldType.STRING, example = "PAID", enumValues = names<CycleStatus>()),
        fieldWithPath("${prefix}attemptNumber").description("회차 안의 시도 번호(1부터)")
            .docsField(JsonFieldType.NUMBER, example = 1, format = "int32", minimum = 1),
        fieldWithPath("${prefix}status").description("결제 상태")
            .docsField(JsonFieldType.STRING, example = "SUCCEEDED", enumValues = names<AttemptStatus>()),
        fieldWithPath("${prefix}amountKrw").description("결제 금액(원)")
            .docsField(JsonFieldType.NUMBER, example = 9_900, format = "int64"),
        fieldWithPath("${prefix}currency").description("통화")
            .docsField(JsonFieldType.STRING, example = "KRW", enumValues = listOf("KRW")),
        fieldWithPath("${prefix}period").description("확정한 기간, 아직 없으면 갱신 예정 기간. 첫 구매 진행 중이면 null")
            .docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("${prefix}period.start").description("기간 시작(포함)")
            .docsField(JsonFieldType.STRING, format = "date-time", example = PERIOD.start.toString()),
        fieldWithPath("${prefix}period.end").description("기간 끝(미포함)")
            .docsField(JsonFieldType.STRING, format = "date-time", example = PERIOD.end.toString()),
        fieldWithPath("${prefix}completedAt").description("승인·거절이 확정된 시각. 결과를 모르면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "date-time",
                example = DocsFixtures.OCCURRED_AT.toString(),
            ),
        fieldWithPath("${prefix}errorCode").description("거절·격리의 정제된 코드. 없으면 null")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("${prefix}maskedCard").description("PG 가 마스킹한 카드 표시값")
            .docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("${prefix}maskedCard.issuer").description("카드사 코드")
            .docsField(JsonFieldType.STRING, optional = true, contractRequired = true, nullable = true, example = "11"),
        fieldWithPath("${prefix}maskedCard.number").description("마스킹된 카드 번호")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "1234****5678",
            ),
        fieldWithPath("${prefix}maskedCard.cardType").description("카드 종류")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "CREDIT",
            ),
        fieldWithPath("${prefix}payerIsMe").description("이 결제의 결제자가 나인가")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("${prefix}refundStatus").description("이 결제의 가장 최근 환불 상태. 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                enumValues = names<RefundStatus>(),
            ),
        fieldWithPath("${prefix}refundOrigin").description("그 환불의 출처. 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                enumValues = names<RefundOrigin>(),
            ),
    )

    private fun documentError(identifier: String, operation: Operation, vararg parameters: ParameterDescriptor) =
        document(
            identifier = identifier,
            resourceDetails = resource(operation, null, "AppErrorResponse"),
            snippets = arrayOf(
                pathParameters(*parameters),
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
            ),
        )

    private data class Operation(val summary: String, val description: String)

    private fun resource(operation: Operation, requestSchema: String?, responseSchema: String) = resourceDetails()
        .tag("Billing")
        .summary(operation.summary)
        .description(operation.description)
        .responseSchema(Schema(responseSchema))
        .apply { requestSchema?.let { requestSchema(Schema(it)) } }

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun paymentIdParameter() = tsidParameter("paymentId", "결제(승인 시도)의 13자리 TSID", PAYMENT_ID)

    private fun methodIdParameter() = tsidParameter("methodId", "결제 수단의 13자리 TSID", METHOD_ID)

    private inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }

    private companion object {
        const val CANCEL_PATH = "/v1/workspaces/{workspaceId}/billing/subscription/cancel"
        const val RESUME_PATH = "/v1/workspaces/{workspaceId}/billing/subscription/resume"
        const val REFUND_PATH = "/v1/workspaces/{workspaceId}/billing/payments/{paymentId}/refunds"
        const val PAYMENT_PATH = "/v1/workspaces/{workspaceId}/billing/payments/{paymentId}"
        const val MY_PAYMENTS_PATH = "/v1/me/billing/payments"
        const val METHOD_PATH = "/v1/workspaces/{workspaceId}/billing/payment-methods/{methodId}"

        const val SUBSCRIPTION_ID = "0HZX2K7M9Q4C1"
        const val PAYMENT_ID = "0HZX2K7M9Q4C2"
        const val CYCLE_ID = "0HZX2K7M9Q4C3"
        const val REFUND_ID = "0HZX2K7M9Q4C4"
        const val METHOD_ID = "0HZX2K7M9Q4C5"
        const val REQUEST_KEY = "7f1c2a9e-3b4d-4c5e-8f60-1a2b3c4d5e6f"

        val PERIOD = BillingPeriod(Instant.parse("2026-11-11T01:00:00Z"), Instant.parse("2026-12-11T01:00:00Z"))

        val CANCEL = Operation(
            "다음 결제 해지 예약",
            "ADMIN 이 기간 안의 ACTIVE 구독을 해지 예약한다. PG 를 부르지 않고 기간 끝(currentPeriod.end)에 청구 없이 끝난다. " +
                "같은 requestKey 재전송은 다시 적용하지 않고 지금 상태를 돌려주며, expectedVersion 이 다르면 409 BILLING_STATE_CHANGED.",
        )
        val RESUME = Operation(
            "갱신 재개",
            "기간 안에 해지 예약을 푼다. 결제 수단의 결제자 본인만 한다(아니면 403). 즉시 청구하지 않는다. " +
                "기간이 끝났거나 카드가 지워졌거나 버전이 다르면 409 BILLING_STATE_CHANGED.",
        )
        val REFUND = Operation(
            "전액 환불 요청",
            "ADMIN 이 지금 유료 기간의 결제(detail.currentPaymentId)를 전액 환불해 달라고 요청한다. paymentId·금액·구독 버전이 화면이 본 것과 " +
                "다르면 409 BILLING_STATE_CHANGED, 환불 조건(결제 뒤 기간·사용량) 밖이면 409 BILLING_REFUND_NOT_ALLOWED. 미래 갱신은 바로 멈추고 " +
                "취소는 서버 tick 이 한다 — 결제 상세의 refundStatus 로 진행을 읽는다.",
        )
        val GET_PAYMENT = Operation(
            "공간 결제 상세",
            "ADMIN 이 이 공간의 결제 한 건을 본다. 비멤버는 404, ADMIN 이 아니면 403, 이 공간의 결제가 아니면 404 BILLING_PAYMENT_NOT_FOUND.",
        )
        val MY_PAYMENTS = Operation(
            "내 결제 내역",
            "내가 결제자인 결제만 최신순으로 준다. 나간 공간·지운 공간의 결제도 내가 결제한 것이면 보이고(공간 이름은 결제 때의 스냅샷), " +
                "같은 공간이라도 남이 결제한 것은 보이지 않는다.",
        )
        val DELETE_METHOD = Operation(
            "결제 수단 삭제",
            "ADMIN 이 카드를 지운다. 구독이 없거나 해지 예약 중일 때만이고, 살아 있는 구독의 카드는 409 BILLING_METHOD_IN_USE. " +
                "PG 의 빌링키 삭제는 서버가 미정산 거래가 끝난 뒤 한다. 결제·환불 기록은 지우지 않는다.",
        )
    }
}
