package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.CancelBillingSetupService
import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.GetMyBillingSetupService
import com.heymoa.billing.application.GetWorkspaceBillingService
import com.heymoa.billing.application.SubmitBillingCardService
import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.BillingAdminDetail
import com.heymoa.billing.application.dto.BillingAttemptSummary
import com.heymoa.billing.application.dto.BillingEntitlementView
import com.heymoa.billing.application.dto.BillingProductView
import com.heymoa.billing.application.dto.BillingSetupCreated
import com.heymoa.billing.application.dto.BillingSetupStatusResult
import com.heymoa.billing.application.dto.CancelBillingSetupCommand
import com.heymoa.billing.application.dto.CreateBillingSetupCommand
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.application.dto.SubmitBillingCardCommand
import com.heymoa.billing.application.dto.WorkspaceBillingResult
import com.heymoa.billing.application.exception.BillingCardRateLimitedException
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingPeriod
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.MaskedCard
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.DocsFixtures
import com.heymoa.support.docs.WithMockMember
import com.heymoa.support.docs.docsField
import com.heymoa.support.docs.instantField
import com.heymoa.support.docs.tsidField
import com.heymoa.support.docs.tsidParameter
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import io.mockk.every
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.hamcrest.Matchers.containsString
import org.hamcrest.Matchers.not
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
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
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.content
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Instant

class BillingControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var getWorkspaceBillingService: GetWorkspaceBillingService

    @Autowired
    private lateinit var createBillingSetupService: CreateBillingSetupService

    @Autowired
    private lateinit var submitBillingCardService: SubmitBillingCardService

    @Autowired
    private lateinit var cancelBillingSetupService: CancelBillingSetupService

    @Autowired
    private lateinit var getMyBillingSetupService: GetMyBillingSetupService

    // ── GET /v1/workspaces/{workspaceId}/billing ─────────────────────────────

    @Test
    @WithMockMember
    fun `공간 요금제를 조회한다`() {
        every { getWorkspaceBillingService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) } returns
            workspaceBilling()

        mockMvc.perform(get(WORKSPACE_BILLING, DocsFixtures.WORKSPACE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.data.enforced").value(true))
            .andExpect(jsonPath("$.data.product.billingInterval").value("MONTH"))
            .andExpect(jsonPath("$.data.detail.latestAttempt.attemptId").value(ATTEMPT_ID))
            .andDo(
                document(
                    identifier = "getWorkspaceBilling_Success",
                    resourceDetails = resource(GET_BILLING, responseSchema = "WorkspaceBillingResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*workspaceBillingFields())
                                .toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getWorkspaceBillingService(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID) }
    }

    @Test
    @WithMockMember
    fun `멤버가 아닌 공간의 요금제는 찾을 수 없다`() {
        every { getWorkspaceBillingService(any(), any()) } throws WorkspaceNotFoundException()

        mockMvc.perform(get(WORKSPACE_BILLING, DocsFixtures.WORKSPACE_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("WORKSPACE_NOT_FOUND"))
            .andDo(documentError("getWorkspaceBilling_WorkspaceNotFoundException", GET_BILLING, workspaceIdParameter()))
    }

    // ── POST /v1/workspaces/{workspaceId}/billing/setups ─────────────────────

    @Test
    @WithMockMember
    fun `카드 등록을 연다`() {
        every { createBillingSetupService(createCommand()) } returns setupCreated(created = true)

        createSetup()
            .andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.setupId").value(SETUP_ID))
            .andExpect(jsonPath("$.data.registration").doesNotExist())
            .andExpect(jsonPath("$.data.statusUrl").value("/v1/me/billing/setups/$SETUP_ID"))
            .andDo(
                document(
                    identifier = "createBillingSetup_Success",
                    resourceDetails = resource(
                        CREATE_SETUP,
                        requestSchema = "CreateBillingSetupRequest",
                        responseSchema = "BillingSetupCreatedResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter()),
                        requestFields(*createSetupRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*setupCreatedFields()).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { createBillingSetupService(createCommand()) }
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 재전송은 같은 등록을 200 으로 돌려준다`() {
        every { createBillingSetupService(createCommand()) } returns setupCreated(created = false)

        createSetup()
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.setupId").value(SETUP_ID))
    }

    @Test
    @WithMockMember
    fun `카드 등록 요청이 유효하지 않으면 잘못된 요청을 응답한다`() {
        mockMvc.perform(
            post(CREATE_SETUP_PATH, DocsFixtures.WORKSPACE_ID)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .content(
                    """{"purpose":"PURCHASE","expectedProductVersion":"","agreementVersion":"BILLING_TEST_V1","requestKey":""}""",
                ),
        )
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(createSetupError("createBillingSetup_BadRequest"))

        verify(exactly = 0) { createBillingSetupService(any()) }
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 카드 등록을 열 수 없다`() {
        createSetupFails(WorkspaceAccessDeniedException(), 403, "WORKSPACE_ACCESS_DENIED")
    }

    @Test
    @WithMockMember
    fun `결제 집행 대상이 아닌 공간은 카드 등록을 열 수 없다`() {
        createSetupFails(BillingNotAvailableException(), 403, "BILLING_NOT_AVAILABLE")
    }

    @Test
    @WithMockMember
    fun `같은 requestKey 에 다른 본문이면 충돌이다`() {
        createSetupFails(BillingRequestKeyConflictException(), 409, "REQUEST_KEY_CONFLICT")
    }

    @Test
    @WithMockMember
    fun `상품이나 동의 버전이 바뀌었으면 다시 확인시킨다`() {
        createSetupFails(BillingStateChangedException(), 409, "BILLING_STATE_CHANGED")
    }

    @Test
    @WithMockMember
    fun `팀의 구독 처리가 진행 중이면 새 등록을 열지 않는다`() {
        createSetupFails(BillingInProgressException(), 409, "BILLING_IN_PROGRESS")
    }

    // ── POST .../setups/{setupId}/card ───────────────────────────────────────

    @Test
    @WithMockMember
    fun `카드를 제출해 빌키를 발급받는다`() {
        val command = slot<SubmitBillingCardCommand>()
        every { submitBillingCardService(capture(command)) } returns setupStatus(
            setupStatus = SetupStatus.ISSUED,
            stage = SetupStage.PAYMENT,
        )

        submitCard(CARD_BODY)
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.stage").value("PAYMENT"))
            .andExpect(jsonPath("$.data.pollAfterSeconds").value(2))
            .andDo(
                document(
                    identifier = "submitBillingCard_Success",
                    resourceDetails = resource(
                        SUBMIT_CARD,
                        requestSchema = "SubmitBillingCardRequest",
                        responseSchema = "BillingSetupStatusResponse",
                    ),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), setupIdParameter()),
                        requestFields(*cardRequestFields()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*setupStatusFields()).toTypedArray(),
                        ),
                    ),
                ),
            )

        assertThat(command.captured.setupId).isEqualTo(SETUP_ID)
        assertThat(command.captured.card.last4).isEqualTo(TEST_CARD_NUMBER.takeLast(4))
        assertThat(command.captured.toString()).doesNotContain(TEST_CARD_NUMBER)
    }

    @Test
    @WithMockMember
    fun `카드번호 검증에 실패하면 입력값을 싣지 않고 잘못된 요청을 응답한다`() {
        val wrongChecksum = TEST_CARD_NUMBER.dropLast(1) + "2"
        submitCard(CARD_BODY.replace(TEST_CARD_NUMBER, wrongChecksum))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andExpect(jsonPath("$.error.details[0].field").value("cardNumberChecksumValid"))
            .andExpect(content().string(not(containsString(wrongChecksum))))
            .andDo(submitCardError("submitBillingCard_BadRequest"))

        verify(exactly = 0) { submitBillingCardService(any()) }
    }

    @Test
    @WithMockMember
    fun `내 등록이 아니면 카드를 제출할 수 없다`() {
        submitCardFails(BillingSetupNotFoundException(), 404, "BILLING_SETUP_NOT_FOUND")
    }

    @Test
    @WithMockMember
    fun `결과 불명 승인이 있으면 카드를 받지 않는다`() {
        submitCardFails(BillingInProgressException(), 409, "BILLING_IN_PROGRESS")
    }

    @Test
    @WithMockMember
    fun `카드 제출 시도가 상한을 넘으면 PG 를 부르지 않고 429 를 응답한다`() {
        submitCardFails(BillingCardRateLimitedException(), 429, "BILLING_CARD_RATE_LIMITED")
    }

    @Test
    @WithMockMember
    fun `ADMIN 이 아니면 카드를 제출할 수 없다`() {
        submitCardFails(WorkspaceAccessDeniedException(), 403, "WORKSPACE_ACCESS_DENIED")
    }

    private fun submitCard(body: String) = mockMvc.perform(
        post(CARD_PATH, DocsFixtures.WORKSPACE_ID, SETUP_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(body),
    )

    private fun submitCardFails(exception: Exception, status: Int, code: String) {
        every { submitBillingCardService(any()) } throws exception

        submitCard(CARD_BODY)
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(submitCardError("submitBillingCard_${exception.javaClass.simpleName}"))
    }

    private fun submitCardError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource(
            SUBMIT_CARD,
            requestSchema = "SubmitBillingCardRequest",
            responseSchema = "AppErrorResponse",
        ),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter(), setupIdParameter()),
            requestFields(*cardRequestFields()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun cardRequestFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("cardNumber").description("카드번호(숫자 14~16자리, Luhn). 서버는 저장·기록하지 않는다")
            .docsField(JsonFieldType.STRING, example = TEST_CARD_NUMBER),
        fieldWithPath("expiryMonth").description("유효기간 월(MM, 01~12)").docsField(JsonFieldType.STRING, example = "12"),
        fieldWithPath("expiryYear").description("유효기간 연도(YY)").docsField(JsonFieldType.STRING, example = "30"),
        fieldWithPath("identity").description("생년월일 6자리(YYMMDD) 또는 사업자등록번호 10자리")
            .docsField(JsonFieldType.STRING, example = "800101"),
        fieldWithPath("passwordPrefix").description("카드 비밀번호 앞 2자리").docsField(JsonFieldType.STRING, example = "12"),
    )

    // ── POST .../setups/{setupId}/cancel ─────────────────────────────────────

    @Test
    @WithMockMember
    fun `시작 전 등록을 취소한다`() {
        val command = CancelBillingSetupCommand(DocsFixtures.WORKSPACE_ID, DocsFixtures.MEMBER_ID, SETUP_ID)
        every { cancelBillingSetupService(command) } returns setupStatus(
            setupStatus = SetupStatus.CANCELED,
            stage = SetupStage.CLOSED,
            status = SetupProgress.CANCELED,
            actions = listOf(BillingAction.START_PURCHASE),
            pollAfterSeconds = null,
            failureCode = "USER_CANCELED",
        )

        mockMvc.perform(post(CANCEL_PATH, DocsFixtures.WORKSPACE_ID, SETUP_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.setupStatus").value("CANCELED"))
            .andDo(
                document(
                    identifier = "cancelBillingSetup_Success",
                    resourceDetails = resource(CANCEL_SETUP, responseSchema = "BillingSetupStatusResponse"),
                    snippets = arrayOf(
                        pathParameters(workspaceIdParameter(), setupIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*setupStatusFields()).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { cancelBillingSetupService(command) }
    }

    @Test
    @WithMockMember
    fun `발급을 시작한 등록은 취소할 수 없다`() {
        every { cancelBillingSetupService(any()) } throws BillingStateChangedException()

        mockMvc.perform(post(CANCEL_PATH, DocsFixtures.WORKSPACE_ID, SETUP_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isConflict)
            .andExpect(jsonPath("$.error.code").value("BILLING_STATE_CHANGED"))
            .andDo(
                documentError(
                    "cancelBillingSetup_BillingStateChangedException",
                    CANCEL_SETUP,
                    workspaceIdParameter(),
                    setupIdParameter(),
                ),
            )
    }

    // ── GET /v1/me/billing/setups/{setupId} ──────────────────────────────────

    @Test
    @WithMockMember
    fun `내 등록 상태를 조회한다`() {
        every { getMyBillingSetupService(DocsFixtures.MEMBER_ID, SETUP_ID) } returns setupStatus(
            setupStatus = SetupStatus.ISSUED,
            stage = SetupStage.COMPLETED,
            status = SetupProgress.COMPLETED,
            actions = emptyList(),
            pollAfterSeconds = null,
            origin = attemptSummary(AttemptStatus.SUCCEEDED, errorCode = null),
            paidPeriod = PERIOD,
        )

        mockMvc.perform(get(MY_SETUP_PATH, SETUP_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isOk)
            .andExpect(jsonPath("$.data.stage").value("COMPLETED"))
            .andExpect(jsonPath("$.data.paidPeriod.start").value(PERIOD.start.toString()))
            .andDo(
                document(
                    identifier = "getMyBillingSetup_Success",
                    resourceDetails = resource(GET_MY_SETUP, responseSchema = "BillingSetupStatusResponse"),
                    snippets = arrayOf(
                        pathParameters(setupIdParameter()),
                        responseFields(
                            *AppResponseDocumentation.successResponseFields(*setupStatusFields()).toTypedArray(),
                        ),
                    ),
                ),
            )

        verify(exactly = 1) { getMyBillingSetupService(DocsFixtures.MEMBER_ID, SETUP_ID) }
    }

    @Test
    @WithMockMember
    fun `남의 등록은 찾을 수 없다`() {
        every { getMyBillingSetupService(any(), any()) } throws BillingSetupNotFoundException()

        mockMvc.perform(get(MY_SETUP_PATH, SETUP_ID).accept(MediaType.APPLICATION_JSON))
            .andExpect(status().isNotFound)
            .andExpect(jsonPath("$.error.code").value("BILLING_SETUP_NOT_FOUND"))
            .andDo(documentError("getMyBillingSetup_BillingSetupNotFoundException", GET_MY_SETUP, setupIdParameter()))
    }

    // ── 공통 ────────────────────────────────────────────────────────────────

    private fun createSetup(): ResultActions = mockMvc.perform(
        post(CREATE_SETUP_PATH, DocsFixtures.WORKSPACE_ID)
            .contentType(MediaType.APPLICATION_JSON)
            .accept(MediaType.APPLICATION_JSON)
            .content(
                objectMapper.writeValueAsString(
                    mapOf(
                        "purpose" to "PURCHASE",
                        "expectedProductVersion" to PRODUCT_VERSION,
                        "agreementVersion" to AGREEMENT_VERSION,
                        "requestKey" to REQUEST_KEY,
                    ),
                ),
            ),
    )

    private fun createSetupFails(exception: BaseException, status: Int, code: String) {
        every { createBillingSetupService(any()) } throws exception

        createSetup()
            .andExpect(status().`is`(status))
            .andExpect(jsonPath("$.error.code").value(code))
            .andDo(createSetupError("createBillingSetup_${exception.javaClass.simpleName}"))
    }

    private fun createSetupError(identifier: String) = document(
        identifier = identifier,
        resourceDetails = resource(
            CREATE_SETUP,
            requestSchema = "CreateBillingSetupRequest",
            responseSchema = "AppErrorResponse",
        ),
        snippets = arrayOf(
            pathParameters(workspaceIdParameter()),
            requestFields(*createSetupRequestFields()),
            responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
        ),
    )

    private fun documentError(identifier: String, operation: Operation, vararg parameters: ParameterDescriptor) =
        document(
            identifier = identifier,
            resourceDetails = resource(operation, responseSchema = "AppErrorResponse"),
            snippets = arrayOf(
                pathParameters(*parameters),
                responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
            ),
        )

    private data class Operation(val summary: String, val description: String)

    private fun resource(operation: Operation, requestSchema: String? = null, responseSchema: String) =
        resourceDetails()
            .tag("Billing")
            .summary(operation.summary)
            .description(operation.description)
            .responseSchema(Schema(responseSchema))
            .apply { requestSchema?.let { requestSchema(Schema(it)) } }

    private fun workspaceIdParameter() = tsidParameter("workspaceId", "워크스페이스의 13자리 TSID", DocsFixtures.WORKSPACE_ID)

    private fun setupIdParameter() = tsidParameter("setupId", "카드 등록의 13자리 TSID", SETUP_ID)

    private fun createSetupRequestFields(): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("purpose").description("PURCHASE 첫 구매·재구매, REPLACE 카드 교체(추가 청구 없음)")
            .docsField(JsonFieldType.STRING, example = "PURCHASE", enumValues = names<SetupPurpose>()),
        fieldWithPath("expectedProductVersion").description("화면이 보여 준 상품 버전. 서버와 다르면 409 BILLING_STATE_CHANGED")
            .docsField(JsonFieldType.STRING, example = PRODUCT_VERSION, minLength = 1, maxLength = 64),
        fieldWithPath("agreementVersion").description("사용자가 동의한 주문서 문구 버전")
            .docsField(JsonFieldType.STRING, example = AGREEMENT_VERSION, minLength = 1, maxLength = 64),
        fieldWithPath("requestKey").description("명령마다 화면이 새로 만드는 키. 같은 키·같은 본문은 같은 등록을 돌려준다")
            .docsField(JsonFieldType.STRING, example = REQUEST_KEY, minLength = 1, maxLength = 100),
    )

    private fun workspaceBillingFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.workspaceId", "워크스페이스 식별자", DocsFixtures.WORKSPACE_ID),
        fieldWithPath(
            "data.enforced",
        ).description(
            "결제 화면을 보여 주는가 — 집행 대상이거나 구매를 시작한 적이 있다(계약이 붙은 구독). false 면 나머지가 null·빈 값. 새 구매(START_PURCHASE)는 집행 대상에만 나오고 아니면 등록 생성이 403 BILLING_NOT_AVAILABLE",
        )
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("data.status").description("구독 상태. 구독 이력이 없으면 FREE")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "ACTIVE",
                enumValues = names<SubscriptionStatus>(),
            ),
        fieldWithPath("data.closedReason")
            .description(
                "구독이 끝난 까닭. status=ENDED 일 때만 있고 아니면 null. UNPAID 는 갱신 결제가 승인되지 않아 끝난 것, " +
                    "EXPIRED 는 해지 예약·청구 중단·상품 변경으로 기간 끝에 끝난 것, REFUNDED 는 환불로 끝난 것",
            )
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "UNPAID",
                enumValues = names<SubscriptionClosedReason>(),
            ),
        fieldWithPath(
            "data.product",
        ).description(
            "판매 상품(시험 fixture)",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath(
            "data.product.planCode",
        ).description("상품 코드(PRO). 버전은 policyVersion").docsField(JsonFieldType.STRING, example = PLAN_CODE),
        fieldWithPath("data.product.policyVersion").description("상품 버전. 등록 요청의 expectedProductVersion 으로 보낸다")
            .docsField(JsonFieldType.STRING, example = PRODUCT_VERSION),
        fieldWithPath(
            "data.product.amountKrw",
        ).description("결제 금액(원)").docsField(JsonFieldType.NUMBER, example = PRO_AMOUNT_KRW, format = "int64"),
        fieldWithPath(
            "data.product.currency",
        ).description("통화").docsField(JsonFieldType.STRING, example = "KRW", enumValues = listOf("KRW")),
        fieldWithPath("data.product.billingInterval").description("결제 주기")
            .docsField(JsonFieldType.STRING, example = "MONTH", enumValues = listOf("MONTH")),
        fieldWithPath("data.product.recordingAllowanceMinutes").description("기간당 녹음 제공량(분). null 이면 무제한")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "int64",
            ),
        fieldWithPath("data.product.freeRecordingAllowanceMinutes").description("Free 의 달력월 녹음 제공량(분). 비교표용")
            .docsField(JsonFieldType.NUMBER, example = FREE_ALLOWANCE_MINUTES, format = "int64"),
        fieldWithPath("data.product.agreementVersion").description("주문서 동의 문구 버전")
            .docsField(JsonFieldType.STRING, example = AGREEMENT_VERSION),
        testPaymentNoticeField("data.product.testPaymentNotice"),
        fieldWithPath(
            "data.currentPeriod",
        ).description(
            "현재 이용 기간 [start, end)",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *periodFields("data.currentPeriod"),
        fieldWithPath(
            "data.cancelAtPeriodEnd",
        ).description("기간 끝에 해지 예약 여부").docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath("data.pastDueEndsAt")
            .description("미납 유예의 끝. 갱신 결제가 거절돼 PAST_DUE 일 때만 있고, 이때까지 카드를 다시 등록하면 구독이 이어진다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "date-time",
            ),
        fieldWithPath("data.entitlement").description("지금 유효한 녹음 권한. 유료 지급이 없으면 Free")
            .docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("data.entitlement.kind").description("권한 출처")
            .docsField(JsonFieldType.STRING, example = "PAID", enumValues = names<GrantSourceKind>()),
        fieldWithPath("data.entitlement.planCode").description("지금 플랜의 상품 코드. FREE 또는 PRO")
            .docsField(JsonFieldType.STRING, example = PLAN_CODE, enumValues = listOf("FREE", "PRO")),
        fieldWithPath("data.entitlement.recordingAllowanceMinutes").description("녹음 제공량(분). null 이면 무제한")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "int64",
            ),
        fieldWithPath(
            "data.entitlement.period",
        ).description(
            "유료 권한 기간. Free 는 null",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *periodFields("data.entitlement.period"),
        tsidField(
            "data.mySetupId",
            "내가 연 진행 중 등록. 없으면 null",
            SETUP_ID,
            optional = true,
            contractRequired = true,
            nullable = true,
        ),
        fieldWithPath("data.teamSetupInProgress").description("다른 ADMIN 이 연 진행 중 등록이 있다(내용은 보이지 않는다)")
            .docsField(JsonFieldType.BOOLEAN, example = false),
        fieldWithPath("data.latestAttemptStatus").description("열린 청구 회차의 최신 승인 시도 상태")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "FAILED",
                enumValues = names<AttemptStatus>(),
            ),
        actionsField("data.allowedActions", "화면 분기용 다음 행동(ADMIN 만). 명령의 권한·상태 검사를 대신하지 않는다"),
        fieldWithPath(
            "data.detail",
        ).description(
            "청구 상세. ADMIN 에게만 있다",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath("data.detail.subscriptionVersion").description("구독 버전. 해지·재개의 expectedVersion")
            .docsField(JsonFieldType.NUMBER, example = 3, format = "int64"),
        tsidField(
            "data.detail.openCycleId",
            "결과를 기다리는 열린 청구 회차. 없으면 null",
            CYCLE_ID,
            optional = true,
            contractRequired = true,
            nullable = true,
        ),
        fieldWithPath(
            "data.detail.latestAttempt",
        ).description(
            "열린 회차의 최신 승인 시도",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *attemptFields("data.detail.latestAttempt"),
        fieldWithPath(
            "data.detail.refundedAttempt",
        ).description(
            "가장 최근 환불(보상 취소 포함)이 걸린 승인 시도. 열린 회차가 없어도 취소 진행·완료를 보인다. 없으면 null",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *attemptFields("data.detail.refundedAttempt"),
        fieldWithPath("data.detail.methodVersion").description("유효한 결제 수단 버전")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = 1,
                format = "int64",
            ),
        fieldWithPath(
            "data.detail.maskedCard",
        ).description(
            "PG 가 마스킹한 카드 표시값",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        fieldWithPath(
            "data.detail.maskedCard.issuer",
        ).description(
            "카드사",
        ).docsField(JsonFieldType.STRING, optional = true, contractRequired = true, nullable = true, example = "11"),
        fieldWithPath("data.detail.maskedCard.number").description("마스킹된 카드 번호")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "1234****5678",
            ),
        fieldWithPath(
            "data.detail.maskedCard.cardType",
        ).description(
            "카드 종류",
        ).docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            nullable = true,
            example = "CREDIT",
        ),
        fieldWithPath("data.detail.methodPayerIsMe").description("결제 수단의 결제자가 나인가")
            .docsField(JsonFieldType.BOOLEAN, example = true),
        fieldWithPath("data.detail.currentPaymentId")
            .description("지금 유료 기간의 결제(환불 요청의 paymentId). 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = ATTEMPT_ID,
            ),
        fieldWithPath("data.detail.methodId").description("ACTIVE 결제 수단(수단 삭제의 methodId). 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = METHOD_ID,
            ),
        fieldWithPath("data.detail.nextChargeAmountKrw")
            .description(
                "다음 갱신이 실제로 청구할 금액(원). 직전에 결제한 회차의 동의 금액이라 product.amountKrw 와 다를 수 있다. " +
                    "다음 결제가 없으면(Free·해지 예약·청구 중단·상품 버전 변경·종료) null",
            )
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = PRO_AMOUNT_KRW,
                format = "int64",
            ),
    )

    private fun setupCreatedFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.setupId", "카드 등록 식별자", SETUP_ID),
        fieldWithPath(
            "data.purpose",
        ).description(
            "등록 용도",
        ).docsField(JsonFieldType.STRING, example = "PURCHASE", enumValues = names<SetupPurpose>()),
        fieldWithPath(
            "data.status",
        ).description("등록 상태").docsField(JsonFieldType.STRING, example = "CREATED", enumValues = names<SetupStatus>()),
        fieldWithPath(
            "data.planCode",
        ).description("굳힌 상품 코드").docsField(JsonFieldType.STRING, example = PLAN_CODE),
        fieldWithPath(
            "data.amountKrw",
        ).description("굳힌 결제 금액(원)").docsField(JsonFieldType.NUMBER, example = PRO_AMOUNT_KRW, format = "int64"),
        fieldWithPath(
            "data.currency",
        ).description("통화").docsField(JsonFieldType.STRING, example = "KRW", enumValues = listOf("KRW")),
        fieldWithPath("data.recordingAllowanceMinutes").description("굳힌 녹음 제공량(분). null 이면 무제한")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                format = "int64",
            ),
        fieldWithPath(
            "data.agreementVersion",
        ).description("동의한 주문서 문구 버전").docsField(JsonFieldType.STRING, example = AGREEMENT_VERSION),
        fieldWithPath("data.provider").description("서버가 정한 PG. 브라우저가 고르지 않는다")
            .docsField(JsonFieldType.STRING, example = "FAKE", enumValues = names<BillingProvider>()),
        testPaymentNoticeField("data.testPaymentNotice"),
        instantField("data.expiresAt", "카드를 제출해야 하는 시각. 지나면 등록이 닫힌다"),
        fieldWithPath("data.statusUrl").description("등록 상태를 다시 읽는 경로")
            .docsField(JsonFieldType.STRING, example = "/v1/me/billing/setups/$SETUP_ID"),
    )

    private fun setupStatusFields(): Array<FieldDescriptor> = arrayOf(
        tsidField("data.setupId", "카드 등록 식별자", SETUP_ID),
        tsidField(
            "data.workspaceId",
            "대상 워크스페이스. 권한을 잃었으면(ACCESS_LOST) null",
            DocsFixtures.WORKSPACE_ID,
            optional = true,
            contractRequired = true,
            nullable = true,
        ),
        fieldWithPath(
            "data.purpose",
        ).description(
            "등록 용도",
        ).docsField(JsonFieldType.STRING, example = "PURCHASE", enumValues = names<SetupPurpose>()),
        fieldWithPath("data.setupStatus").description("등록의 내부 상태")
            .docsField(JsonFieldType.STRING, example = "ISSUING", enumValues = names<SetupStatus>()),
        fieldWithPath(
            "data.stage",
        ).description(
            "화면의 큰 단계",
        ).docsField(JsonFieldType.STRING, example = "BILLING_KEY", enumValues = names<SetupStage>()),
        fieldWithPath("data.status").description("단계 안의 상태")
            .docsField(JsonFieldType.STRING, example = "PROCESSING", enumValues = names<SetupProgress>()),
        actionsField("data.allowedActions", "화면 분기용 다음 행동. 명령의 권한·상태 검사를 대신하지 않는다"),
        fieldWithPath("data.pollAfterSeconds").description("다시 조회할 간격(초). 진행 중이 아니면 null")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = 2,
                format = "int32",
            ),
        fieldWithPath("data.amountKrw").description("굳힌 결제 금액(원). ACCESS_LOST 면 null")
            .docsField(
                JsonFieldType.NUMBER,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = PRO_AMOUNT_KRW,
                format = "int64",
            ),
        fieldWithPath("data.provider").description("등록에 고정된 PG. ACCESS_LOST 면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "FAKE",
                enumValues = names<BillingProvider>(),
            ),
        fieldWithPath("data.planCode").description("등록에 고정된 상품 코드. ACCESS_LOST 면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = PLAN_CODE,
            ),
        testPaymentNoticeField("data.testPaymentNotice"),
        fieldWithPath("data.failureCode").description("등록이 닫힌 정제된 사유 코드(PG 원문 메시지 아님)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "USER_CANCELED",
            ),
        fieldWithPath(
            "data.originAttempt",
        ).description(
            "이 등록이 만든 첫 승인 시도",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *attemptFields("data.originAttempt"),
        fieldWithPath("data.latestAttempt").description("그 회차의 최신 시도. 재결제가 없어 originAttempt 와 같다")
            .docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *attemptFields("data.latestAttempt"),
        fieldWithPath(
            "data.paidPeriod",
        ).description(
            "지급된 유료 기간 [start, end)",
        ).docsField(JsonFieldType.OBJECT, optional = true, contractRequired = true, nullable = true),
        *periodFields("data.paidPeriod"),
        fieldWithPath("data.statusUrl").description("등록 상태를 다시 읽는 경로")
            .docsField(JsonFieldType.STRING, example = "/v1/me/billing/setups/$SETUP_ID"),
    )

    // 값이 없는 예시에서도 하위 필드 계약이 남도록 optional + contractRequired 로 적는다
    private fun periodFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        fieldWithPath("$prefix.start").description("기간 시작(포함)")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                example = PERIOD.start.toString(),
                format = "date-time",
            ),
        fieldWithPath("$prefix.end").description("기간 끝(제외). 다음 기간의 시작")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                example = PERIOD.end.toString(),
                format = "date-time",
            ),
    )

    private fun attemptFields(prefix: String): Array<FieldDescriptor> = arrayOf(
        tsidField("$prefix.attemptId", "승인 시도 식별자", ATTEMPT_ID, optional = true, contractRequired = true),
        tsidField("$prefix.cycleId", "청구 회차 식별자", CYCLE_ID, optional = true, contractRequired = true),
        fieldWithPath("$prefix.attemptNumber").description("회차 안의 시도 번호(1부터)")
            .docsField(JsonFieldType.NUMBER, optional = true, contractRequired = true, example = 1, format = "int32"),
        fieldWithPath("$prefix.status").description("승인 시도 상태. UNKNOWN 은 결과 확인 중이며 실패가 아니다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                example = "FAILED",
                enumValues = names<AttemptStatus>(),
            ),
        fieldWithPath("$prefix.errorCode").description("확정 거절의 정제된 코드")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "REJECT_CARD_PAYMENT",
            ),
        fieldWithPath("$prefix.requiresManualReview").description("자동 확인을 멈추고 수동 확인이 필요한가")
            .docsField(JsonFieldType.BOOLEAN, optional = true, contractRequired = true, example = false),
        fieldWithPath("$prefix.refundStatus")
            .description("이 승인에 걸린 가장 최근 환불(취소)의 상태. 없으면 null. UNKNOWN 은 취소 결과 확인 중이며 실패가 아니다")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "SUCCEEDED",
                enumValues = names<RefundStatus>(),
            ),
        fieldWithPath("$prefix.refundOrigin")
            .description("그 환불의 출처. COMPENSATION 은 승인 뒤 권한을 줄 수 없어 시스템이 연 보상 취소다. 없으면 null")
            .docsField(
                JsonFieldType.STRING,
                optional = true,
                contractRequired = true,
                nullable = true,
                example = "COMPENSATION",
                enumValues = names<RefundOrigin>(),
            ),
    )

    private fun testPaymentNoticeField(path: String) = fieldWithPath(path)
        .description("시험 결제 안내. SIMULATED_NO_CHARGE 청구 없음(fake·나이스페이 샌드박스). 실결제는 null")
        .docsField(
            JsonFieldType.STRING,
            optional = true,
            contractRequired = true,
            nullable = true,
            example = "SIMULATED_NO_CHARGE",
            enumValues = names<TestPaymentNotice>(),
        )

    private fun actionsField(path: String, description: String) = fieldWithPath(path)
        .description(description)
        .docsField(
            JsonFieldType.ARRAY,
            itemType = "string",
            itemExample = "START_PURCHASE",
            itemEnumValues = names<BillingAction>(),
        )

    private fun createCommand() = CreateBillingSetupCommand(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        userId = DocsFixtures.MEMBER_ID,
        purpose = SetupPurpose.PURCHASE,
        requestKey = REQUEST_KEY,
        expectedProductVersion = PRODUCT_VERSION,
        agreementVersion = AGREEMENT_VERSION,
    )

    private fun setupCreated(created: Boolean) = BillingSetupCreated(
        setupId = SETUP_ID,
        purpose = SetupPurpose.PURCHASE,
        status = SetupStatus.CREATED,
        planCode = PLAN_CODE,
        amountKrw = PRO_AMOUNT_KRW,
        currency = "KRW",
        recordingAllowanceMinutes = null,
        agreementVersion = AGREEMENT_VERSION,
        provider = BillingProvider.FAKE,
        testPaymentNotice = TestPaymentNotice.SIMULATED_NO_CHARGE,
        expiresAt = DocsFixtures.OCCURRED_AT,
        created = created,
    )

    private fun attemptSummary(status: AttemptStatus, errorCode: String? = "REJECT_CARD_PAYMENT") =
        BillingAttemptSummary(ATTEMPT_ID, CYCLE_ID, 1, status, errorCode, requiresManualReview = false)

    private fun setupStatus(
        setupStatus: SetupStatus = SetupStatus.ISSUING,
        stage: SetupStage = SetupStage.BILLING_KEY,
        status: SetupProgress = SetupProgress.PROCESSING,
        actions: List<BillingAction> = listOf(BillingAction.REFRESH_STATUS),
        pollAfterSeconds: Int? = 2,
        failureCode: String? = null,
        origin: BillingAttemptSummary? = null,
        paidPeriod: BillingPeriod? = null,
    ) = BillingSetupStatusResult(
        setupId = SETUP_ID,
        workspaceId = DocsFixtures.WORKSPACE_ID,
        purpose = SetupPurpose.PURCHASE,
        setupStatus = setupStatus,
        stage = stage,
        status = status,
        allowedActions = actions,
        pollAfterSeconds = pollAfterSeconds,
        amountKrw = PRO_AMOUNT_KRW,
        provider = BillingProvider.FAKE,
        planCode = PLAN_CODE,
        testPaymentNotice = TestPaymentNotice.SIMULATED_NO_CHARGE,
        failureCode = failureCode,
        originAttempt = origin,
        latestAttempt = origin,
        paidPeriod = paidPeriod,
    )

    private fun workspaceBilling() = WorkspaceBillingResult(
        workspaceId = DocsFixtures.WORKSPACE_ID,
        enforced = true,
        status = SubscriptionStatus.ACTIVE,
        product = BillingProductView(
            planCode = PLAN_CODE,
            policyVersion = PRODUCT_VERSION,
            amountKrw = PRO_AMOUNT_KRW,
            currency = "KRW",
            recordingAllowanceMinutes = null,
            freeRecordingAllowanceMinutes = FREE_ALLOWANCE_MINUTES,
            agreementVersion = AGREEMENT_VERSION,
            testPaymentNotice = TestPaymentNotice.SIMULATED_NO_CHARGE,
        ),
        currentPeriod = PERIOD,
        cancelAtPeriodEnd = false,
        entitlement = BillingEntitlementView(GrantSourceKind.PAID, PLAN_CODE, null, PERIOD),
        mySetupId = null,
        teamSetupInProgress = false,
        latestAttemptStatus = AttemptStatus.SUCCEEDED,
        allowedActions = emptyList(),
        detail = BillingAdminDetail(
            subscriptionVersion = 3,
            openCycleId = null,
            latestAttempt = attemptSummary(AttemptStatus.SUCCEEDED, errorCode = null),
            methodVersion = 1,
            maskedCard = MaskedCard("11", "1234****5678", "CREDIT"),
            methodPayerIsMe = true,
            currentPaymentId = ATTEMPT_ID,
            methodId = METHOD_ID,
            nextChargeAmountKrw = PRO_AMOUNT_KRW,
        ),
    )

    private inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }

    private companion object {
        /** 설정 기본값을 그대로 쓴다 — 가격을 바꾸면 예시도 따라온다. */
        val PRO_AMOUNT_KRW = BillingProperties.Plan().amountKrw
        val FREE_ALLOWANCE_MINUTES = BillingProperties.Free().recordingAllowanceMinutes
        const val WORKSPACE_BILLING = "/v1/workspaces/{workspaceId}/billing"
        const val CREATE_SETUP_PATH = "/v1/workspaces/{workspaceId}/billing/setups"
        const val CARD_PATH = "/v1/workspaces/{workspaceId}/billing/setups/{setupId}/card"
        const val CANCEL_PATH = "/v1/workspaces/{workspaceId}/billing/setups/{setupId}/cancel"
        const val MY_SETUP_PATH = "/v1/me/billing/setups/{setupId}"

        const val SETUP_ID = "0HZX2K7M9Q4B1"
        const val CYCLE_ID = "0HZX2K7M9Q4B2"
        const val ATTEMPT_ID = "0HZX2K7M9Q4B3"
        const val OTHER_ATTEMPT_ID = "0HZX2K7M9Q4B4"
        const val METHOD_ID = "0HZX2K7M9Q4B5"
        const val PRODUCT_VERSION = "TEST_MONTHLY_V1"
        const val PLAN_CODE = "PRO"
        const val AGREEMENT_VERSION = "BILLING_TEST_V1"
        const val REQUEST_KEY = "7f1c2a9e-3b4d-4c5e-8f60-1a2b3c4d5e6f"

        /** 널리 알려진 시험 카드번호(Luhn 이 맞다). */
        const val TEST_CARD_NUMBER = "4111111111111111"
        const val CARD_BODY =
            """{"cardNumber":"$TEST_CARD_NUMBER","expiryMonth":"12","expiryYear":"30","identity":"800101","passwordPrefix":"12"}"""

        val PERIOD = BillingPeriod(Instant.parse("2026-11-11T01:00:00Z"), Instant.parse("2026-12-11T01:00:00Z"))

        val GET_BILLING = Operation(
            "공간 요금제 조회",
            "멤버 누구나 집행 여부·상품·구독 상태·권한을 본다. 청구 상세(detail)와 allowedActions 는 ADMIN 에게만 있다. " +
                "구독 이력이 없으면 FREE 로 답하고 아무것도 만들지 않는다.",
        )
        val CREATE_SETUP = Operation(
            "카드 등록 열기",
            "ADMIN 이 주문서 동의 뒤 카드 등록을 연다. 금액·provider 는 받지 않고 서버가 상품 버전으로 정해 굳힌다. " +
                "PG 를 부르지 않는다 — 다음은 카드 제출이다. 새로 연 등록은 201, 같은 requestKey 재전송·본인 진행 중 등록은 200 이다. " +
                "다른 ADMIN 의 진행 중 등록이 있으면 409 BILLING_IN_PROGRESS.",
        )
        val SUBMIT_CARD = Operation(
            "카드 제출(빌키 발급)",
            "등록을 연 사람이며 지금 ADMIN 인 사람이 카드 정보를 보낸다. 서버는 요청을 처리하는 동안에만 카드 정보를 쓰고(저장·기록하지 않는다) " +
                "PG 에 빌키 발급을 한 번 보낸다. 발급되면 ISSUED 이고 첫 승인은 서버 tick 이 보낸다(statusUrl 을 다시 읽는다). " +
                "거절은 ISSUE_REJECTED, 응답을 잃으면 ISSUE_UNKNOWN 이고 둘 다 새 등록부터다(다시 보내지 않는다). " +
                "같은 등록의 동시 제출은 하나만 발급하고 나머지는 지금 상태(ISSUING)를 받는다. 검증 실패는 400 이고 입력값을 싣지 않는다. " +
                "PG 발급까지 간 제출이 사용자당 10분 5회·공간당 1시간 10회를 넘으면 PG 를 부르지 않고 429 BILLING_CARD_RATE_LIMITED 다.",
        )
        val CANCEL_SETUP = Operation(
            "카드 등록 취소",
            "원 등록자가 시작 전(CREATED) 등록을 닫는다. 이미 닫힌 등록은 그대로 돌려주고, 발급을 시작한 등록은 409 BILLING_STATE_CHANGED.",
        )
        val GET_MY_SETUP = Operation(
            "내 카드 등록 상태",
            "원 등록자 전용 등록 상태. 남의 등록은 404. 그 공간의 ADMIN 이 아니게 됐으면 stage=ACCESS_LOST 와 상태만 준다. 조회는 실행을 트리거하지 않는다.",
        )
    }
}
