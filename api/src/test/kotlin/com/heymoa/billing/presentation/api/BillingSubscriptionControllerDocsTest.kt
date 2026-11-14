package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.CancelBillingSubscriptionService
import com.heymoa.billing.application.DeleteBillingPaymentMethodService
import com.heymoa.billing.application.GetBillingPaymentService
import com.heymoa.billing.application.GetMyBillingPaymentsService
import com.heymoa.billing.application.GetWorkspaceBillingPaymentsService
import com.heymoa.billing.application.ResumeBillingSubscriptionService
import com.heymoa.billing.application.dto.BillingPaymentDetail
import com.heymoa.billing.application.dto.BillingSubscriptionState
import com.heymoa.billing.application.dto.ChangeBillingSubscriptionCommand
import com.heymoa.billing.application.dto.DeleteBillingPaymentMethodCommand
import com.heymoa.billing.application.dto.WorkspaceBillingPayment
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingMethodInUseException
import com.heymoa.billing.application.exception.BillingPaymentMethodNotFoundException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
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
import com.heymoa.shared.infra.BillingProperties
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
    private lateinit var getBillingPaymentService: GetBillingPaymentService

    @Autowired
    private lateinit var getMyBillingPaymentsService: GetMyBillingPaymentsService

    @Autowired
    private lateinit var getWorkspaceBillingPaymentsService: GetWorkspaceBillingPaymentsService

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
    fun `ADMIN 이 아니면 재개할 수 없다`() {
        changeFails(RESUME_PATH, RESUME, "resumeBillingSubscription", WorkspaceAccessDeniedException(), 403)
    }

    @Test
    @WithMockMember
    fun `기간이 끝났거나 버전이 바뀌었으면 재개를 다시 확인시킨다`() {
        changeFails(RESUME_PATH, RESUME, "resumeBillingSubscription", BillingStateChangedException(), 409)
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
            .andExpect(jsonPath("$.data.receiptUrl").value(RECEIPT_URL))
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
            .andExpect(jsonPath("$.data.payments[0].receiptUrl").value(RECEIPT_URL))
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

    @Test
    @WithMockMember
    fun `공간 결제 내역을 조회한다`() {
        every { getWorkspaceBillingPaymentsService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns
            listOf(WorkspaceBillingPayment(payment().copy(maskedCard = null, payerIsMe = false), "김결제"))

        mockMvc.perform(get(PAYMENTS_PATH, DocsFixtures.WORKSPACE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.payments[0].payerName").value("김결제"))
            .andExpect(jsonPath("$.data.payments[0].receiptUrl").value(RECEIPT_URL))
            .andExpect(jsonPath("$.data.payments[0].maskedCard").doesNotExist())
            .andDo(
                document(
                    identifier = "getWorkspaceBillingPayments_Success",
                    resourceDetails = resource(WORKSPACE_PAYMENTS, null, "WorkspaceBillingPaymentsResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(
                                fieldWithPath("data.payments").description("이 공간의 결제. 최신순, 최대 100건")
                                    .docsField(JsonFieldType.ARRAY),
                                *paymentFields("data.payments[].", workspaceList = true),
                            ).toTypedArray(),
                        ),
                    ),
                ),
            )
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 공간의 결제 내역은 찾을 수 없다`() {
        workspacePaymentsFail(WorkspaceNotFoundException(), 404)
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 공간 결제 내역을 볼 수 없다`() {
        workspacePaymentsFail(WorkspaceAccessDeniedException(), 403)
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
    fun `이 공간의 카드가 아니면 없는 카드다`() {
        methodFails(BillingPaymentMethodNotFoundException(), 404)
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 카드를 삭제할 수 없다`() {
        methodFails(WorkspaceAccessDeniedException(), 403)
    }

    // ── 공통 ────────────────────────────────────────────────────────────────

    private fun changeCommand() =
        ChangeBillingSubscriptionCommand(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, REQUEST_KEY, 3)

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
        amountKrw = PRO_AMOUNT_KRW,
        currency = "KRW",
        period = PERIOD,
        completedAt = DocsFixtures.OCCURRED_AT,
        errorCode = null,
        maskedCard = MaskedCard("11", "1234****5678", "CREDIT"),
        payerIsMe = true,
        refundStatus = null,
        refundOrigin = null,
        receiptUrl = RECEIPT_URL,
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

    private fun workspacePaymentsFail(e: BaseException, status: Int) {
        every { getWorkspaceBillingPaymentsService(any(), any()) } throws e
        mockMvc.perform(get(PAYMENTS_PATH, DocsFixtures.WORKSPACE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().`is`(status))
            .andDo(
                documentError(
                    "getWorkspaceBillingPayments_${e.javaClass.simpleName}",
                    WORKSPACE_PAYMENTS,
                    workspaceIdParameter(),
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

    /** [workspaceList] 면 공간 결제 내역의 항목이다 — 카드 표시값이 없고 결제자 이름이 있다. */
    private fun paymentFields(prefix: String, workspaceList: Boolean = false): Array<FieldDescriptor> = listOfNotNull(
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
            .docsField(JsonFieldType.NUMBER, example = PRO_AMOUNT_KRW, format = "int64"),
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
        *if (workspaceList) emptyArray<FieldDescriptor>() else cardFields(prefix),
        fieldWithPath("${prefix}payerIsMe").description("이 결제의 결제자가 나인가")
            .docsField(JsonFieldType.BOOLEAN, example = !workspaceList),
        if (workspaceList) {
            fieldWithPath("${prefix}payerName").description("그 결제에 쓴 수단을 등록한 사용자의 이름. 탈퇴해 알 수 없으면 null")
                .docsField(
                    JsonFieldType.STRING,
                    optional = true,
                    contractRequired = true,
                    nullable = true,
                    example = "김결제",
                )
        } else {
            null
        },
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
        fieldWithPath("${prefix}receiptUrl")
            .description("PG 의 매출전표 주소(https). 승인 때 받지 못했으면 null. 환불된 결제도 싣는다(매출전표가 취소를 보여 준다)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = RECEIPT_URL,
            ),
    ).toTypedArray()

    private fun cardFields(prefix: String): Array<FieldDescriptor> = arrayOf(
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
        const val PAYMENT_PATH = "/v1/workspaces/{workspaceId}/billing/payments/{paymentId}"
        const val PAYMENTS_PATH = "/v1/workspaces/{workspaceId}/billing/payments"
        const val MY_PAYMENTS_PATH = "/v1/me/billing/payments"
        const val METHOD_PATH = "/v1/workspaces/{workspaceId}/billing/payment-methods/{methodId}"

        /** 설정 기본값을 그대로 쓴다 — 가격을 바꾸면 예시도 따라온다. */
        val PRO_AMOUNT_KRW = BillingProperties.Plan().amountKrw

        const val SUBSCRIPTION_ID = "0HZX2K7M9Q4C1"
        const val PAYMENT_ID = "0HZX2K7M9Q4C2"
        const val RECEIPT_URL = "https://npg.nicepay.co.kr/issue/IssueLoader.do?type=0&TID=nictest04m0116261111"
        const val CYCLE_ID = "0HZX2K7M9Q4C3"
        const val METHOD_ID = "0HZX2K7M9Q4C5"
        const val REQUEST_KEY = "7f1c2a9e-3b4d-4c5e-8f60-1a2b3c4d5e6f"

        val PERIOD = BillingPeriod(Instant.parse("2026-11-11T01:00:00Z"), Instant.parse("2026-12-11T01:00:00Z"))

        val CANCEL = Operation(
            "다음 결제 해지 예약",
            "ADMIN 이 기간 안의 ACTIVE 구독을 해지 예약한다. PG 를 부르지 않고 기간 끝(currentPeriod.end)에 청구 없이 끝난다. " +
                "갱신 결과를 기다리는 동안에도 받는다 — 확인 중인 갱신이 승인되면 그 기간 끝에 끝나고, 거절되면 미납 유예(PAST_DUE)가 된다. " +
                "미납 유예 중이면 예약이 아니라 그 자리에서 끝난다(ENDED/EXPIRED, 재청구 결과를 기다리는 중이면 409 BILLING_IN_PROGRESS). " +
                "같은 requestKey 재전송은 다시 적용하지 않고 지금 상태를 돌려주며, expectedVersion 이 다르면 409 BILLING_STATE_CHANGED.",
        )
        val RESUME = Operation(
            "갱신 재개",
            "기간 안에 해지 예약을 푼다. ADMIN 누구나 한다(아니면 403). 즉시 청구하지 않는다. 기간이 끝났거나 카드가 지워졌거나 " +
                "카드를 등록한 사람이 ADMIN 이 아니게 돼 청구가 멈췄거나 버전이 다르면 409 BILLING_STATE_CHANGED.",
        )
        val GET_PAYMENT = Operation(
            "공간 결제 상세",
            "ADMIN 이 이 공간의 결제 한 건을 본다. 비멤버는 404, ADMIN 이 아니면 403, 이 공간의 결제가 아니면 404 BILLING_PAYMENT_NOT_FOUND.",
        )
        val WORKSPACE_PAYMENTS = Operation(
            "공간 결제 내역",
            "ADMIN 이면 누구나(결제자가 아니어도) 이 공간의 결제를 최신순으로 본다(최대 100건, 아직 보내지 않은 결제는 빠진다). " +
                "결제자 이름을 주고 카드 표시값은 주지 않는다. 비멤버는 404, ADMIN 이 아니면 403.",
        )
        val MY_PAYMENTS = Operation(
            "내 결제 내역",
            "내가 결제자인 결제만 최신순으로 준다. 나간 공간·지운 공간의 결제도 내가 결제한 것이면 보이고(공간 이름은 결제 때의 스냅샷), " +
                "같은 공간이라도 남이 결제한 것은 보이지 않는다.",
        )
        val DELETE_METHOD = Operation(
            "결제 수단 삭제",
            "ADMIN 이 카드를 지운다. 구독이 없거나 해지 예약 중일 때만이고, 살아 있는 구독의 카드는 409 BILLING_METHOD_IN_USE, " +
                "이 공간의 카드가 아니면 404 BILLING_PAYMENT_METHOD_NOT_FOUND. " +
                "PG 의 빌링키 삭제는 서버가 미정산 거래가 끝난 뒤 한다. 결제·환불 기록은 지우지 않는다.",
        )
    }
}
