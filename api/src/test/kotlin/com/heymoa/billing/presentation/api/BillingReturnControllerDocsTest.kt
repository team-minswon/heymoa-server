package com.heymoa.billing.presentation.api

import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.document
import com.epages.restdocs.apispec.MockMvcRestDocumentationWrapper.resourceDetails
import com.epages.restdocs.apispec.Schema
import com.heymoa.billing.application.ReceiveBillingCallbackService
import com.heymoa.billing.application.dto.BillingCallbackOutcome
import com.heymoa.billing.application.dto.BillingCallbackReceived
import com.heymoa.billing.application.dto.ReceiveBillingCallbackCommand
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.support.docs.AbstractDocsTest
import com.heymoa.support.docs.AppResponseDocumentation
import com.heymoa.support.docs.docsParameter
import io.mockk.every
import io.mockk.verify
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.restdocs.headers.HeaderDocumentation.headerWithName
import org.springframework.restdocs.headers.HeaderDocumentation.responseHeaders
import org.springframework.restdocs.mockmvc.RestDocumentationRequestBuilders.get
import org.springframework.restdocs.payload.PayloadDocumentation.responseFields
import org.springframework.restdocs.request.ParameterDescriptor
import org.springframework.restdocs.request.RequestDocumentation.parameterWithName
import org.springframework.restdocs.request.RequestDocumentation.queryParameters
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.header
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status

/** 공개 callback 의 303 리다이렉트 계약. 위조 state·중복·만료 쿠키는 `BillingReturnControllerApiTest` 가 실제 DB 로 본다. */
class BillingReturnControllerDocsTest : AbstractDocsTest() {
    @Autowired
    private lateinit var receiveBillingCallbackService: ReceiveBillingCallbackService

    @Test
    fun `카드 인증 성공 callback 을 받아 민감값 없는 등록 화면으로 보낸다`() {
        val command = ReceiveBillingCallbackCommand(
            SETUP_ID,
            STATE,
            BillingCallbackOutcome.SUCCESS,
            BILLING_KEY,
            CUSTOMER_KEY,
            null,
        )
        every { receiveBillingCallbackService(command) } returns
            BillingCallbackReceived(SETUP_ID, SetupStatus.AUTHORIZED)

        mockMvc.perform(
            get("/v1/billing/returns/success")
                .param("setupId", SETUP_ID)
                .param("state", STATE)
                .param("billingKey", BILLING_KEY)
                .param("customerKey", CUSTOMER_KEY),
        )
            .andExpect(status().isSeeOther)
            .andExpect(header().string(HttpHeaders.LOCATION, WEB_SETUP_URL))
            .andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
            .andExpect(header().string("Referrer-Policy", "no-referrer"))
            .andDo(
                document(
                    identifier = "receiveBillingSuccess_Success",
                    resourceDetails = resource(SUCCESS_SUMMARY, SUCCESS_DESCRIPTION),
                    snippets = arrayOf(
                        queryParameters(
                            setupIdParameter(),
                            stateParameter(),
                            optional(
                                "billingKey",
                                "브라우저가 PG 에서 가져온 빌링키. 믿지 않고 PG 조회로 확인한다. 페이플은 POST 폼으로 싣는다(같은 이름)",
                                BILLING_KEY,
                                512,
                            ),
                            optional("customerKey", "PG 가 돌려준 고객 키. 등록이 굳힌 값과 다르면 거절한다", CUSTOMER_KEY, 300),
                        ),
                        redirectHeaders(),
                    ),
                ),
            )

        verify(exactly = 1) { receiveBillingCallbackService(command) }
    }

    @Test
    fun `카드 인증 실패 callback 을 받아 같은 등록 화면으로 보낸다`() {
        val command = ReceiveBillingCallbackCommand(
            SETUP_ID,
            STATE,
            BillingCallbackOutcome.FAIL,
            null,
            null,
            "PAY_PROCESS_CANCELED",
        )
        every { receiveBillingCallbackService(command) } returns BillingCallbackReceived(SETUP_ID, SetupStatus.CANCELED)

        mockMvc.perform(
            get("/v1/billing/returns/fail")
                .param("setupId", SETUP_ID)
                .param("state", STATE)
                .param("code", "PAY_PROCESS_CANCELED"),
        )
            .andExpect(status().isSeeOther)
            .andExpect(header().string(HttpHeaders.LOCATION, WEB_SETUP_URL))
            .andDo(
                document(
                    identifier = "receiveBillingFail_Success",
                    resourceDetails = resource(FAIL_SUMMARY, FAIL_DESCRIPTION),
                    snippets = arrayOf(
                        queryParameters(
                            setupIdParameter(),
                            stateParameter(),
                            optional(
                                "code",
                                "PG 오류 코드. 정해진 모양만 저장하고 나머지는 PROVIDER_ERROR 로 접는다",
                                "PAY_PROCESS_CANCELED",
                                256,
                            ),
                        ),
                        redirectHeaders(),
                    ),
                ),
            )

        verify(exactly = 1) { receiveBillingCallbackService(command) }
    }

    @Test
    fun `setupId 가 TSID 가 아니면 보낼 화면이 없어 잘못된 요청이다`() {
        mockMvc.perform(get("/v1/billing/returns/success").param("setupId", "not-a-tsid").param("state", STATE))
            .andExpect(status().isBadRequest)
            .andExpect(jsonPath("$.error.code").value("BAD_REQUEST"))
            .andDo(
                document(
                    identifier = "receiveBillingSuccess_BillingCallbackRejectedException",
                    resourceDetails = resource(
                        SUCCESS_SUMMARY,
                        SUCCESS_DESCRIPTION,
                    ).responseSchema(Schema("AppErrorResponse")),
                    snippets = arrayOf(
                        queryParameters(
                            parameterWithName(
                                "setupId",
                            ).description("카드 등록의 13자리 TSID").docsParameter(example = "not-a-tsid"),
                            stateParameter(),
                        ),
                        responseFields(*AppResponseDocumentation.errorResponseFields().toTypedArray()),
                    ),
                ),
            )

        verify(exactly = 0) { receiveBillingCallbackService(any()) }
    }

    private fun resource(summary: String, description: String) =
        resourceDetails().tag("Billing").summary(summary).description(description)

    private fun setupIdParameter(): ParameterDescriptor = parameterWithName("setupId")
        .description("서버가 callback 주소에 미리 넣은 카드 등록의 13자리 TSID")
        .docsParameter(example = SETUP_ID, pattern = "^[0-9A-HJKMNP-TV-Z]{13}$")

    private fun stateParameter(): ParameterDescriptor = parameterWithName("state")
        .description("서버가 callback 주소에 미리 넣은 고엔트로피 값. 등록 하나를 가리킬 뿐 로그인·권한을 대신하지 않는다")
        .docsParameter(example = STATE, maxLength = 128)

    private fun optional(name: String, description: String, example: String, maxLength: Int): ParameterDescriptor =
        parameterWithName(
            name,
        ).description(description).docsParameter(optional = true, example = example, maxLength = maxLength)

    private fun redirectHeaders() = responseHeaders(
        headerWithName(
            HttpHeaders.LOCATION,
        ).description("web 의 등록 결과 화면 `{web}/billing/setups/{setupId}`. 빌링키·state·customerKey 를 싣지 않는다"),
        headerWithName(HttpHeaders.CACHE_CONTROL).description("no-store"),
        headerWithName("Referrer-Policy").description("no-referrer — callback query 가 다음 화면의 Referer 로 새지 않게"),
    )

    private companion object {
        const val SETUP_ID = "0HZX2K7M9Q4B1"
        const val STATE = "Zm9vYmFyYmF6cXV4cXV1eGNvcmdlZ3JhdWx0Z2FycGx5"
        const val BILLING_KEY = "bk_fake_3f2a"
        const val CUSTOMER_KEY = "0b6e4f1a-2c3d-4e5f-9a8b-7c6d5e4f3a2b"
        const val WEB_SETUP_URL = "http://localhost:3000/billing/setups/$SETUP_ID"

        const val SUCCESS_SUMMARY = "카드 인증 성공 callback"
        const val SUCCESS_DESCRIPTION =
            "PG 카드 등록 뒤 브라우저가 오는 공개 경로(로그인 불필요, GET query 와 POST 폼 모두 받는다). 가져온 빌링키를 믿지 않고 " +
                "저장만 한다 — 확인(PG 조회)·승인·권한은 하지 않는다. " +
                "검증에 실패해도(위조 state·다른 customerKey·만료·크기 초과) 같은 303 으로 보낸다 — 등록 화면이 원 등록자 로그인으로 상태를 다시 읽는다. " +
                "setupId 가 TSID 가 아니면 400."
        const val FAIL_SUMMARY = "카드 인증 실패 callback"
        const val FAIL_DESCRIPTION =
            "PG 카드 인증이 취소·실패했을 때 브라우저가 오는 공개 경로. 시작 전 등록만 정제된 코드로 닫고 이미 시작된 등록은 건드리지 않는다. " +
                "응답은 성공 callback 과 같은 303."
    }
}
