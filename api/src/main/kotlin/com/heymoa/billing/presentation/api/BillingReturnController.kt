package com.heymoa.billing.presentation.api

import com.heymoa.billing.application.ReceiveBillingCallbackService
import com.heymoa.billing.application.dto.BillingCallbackOutcome
import com.heymoa.billing.application.dto.ReceiveBillingCallbackCommand
import com.heymoa.billing.application.exception.BillingCallbackRejectedException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import io.hypersistence.tsid.TSID
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.util.UriComponentsBuilder

/**
 * PG 카드 등록 복귀 intake(로그인 없이 브라우저가 온다, `SecurityConfig` 에서 이 두 경로만 공개). **GET query 와 POST 폼을 같이
 * 받는다** — 페이플은 결과를 POST 로 돌려보낸다(D04 5번). setupId·state 는 서버가 조립한 복귀 주소의 query 에, 빌링키·customerKey 는
 * PG 가 싣는 값이다(GET 이면 query, POST 면 폼 — Spring 이 둘을 같은 요청 파라미터로 읽는다). 가져온 빌링키는 믿지 않는다 — 확인은 PG 조회로 한다.
 *
 * 응답은 프로토콜이 정하는 리다이렉트다 — `303` + `Location: {web}/billing/setups/{setupId}` + `no-store` + `no-referrer`.
 * Location 에는 빌링키·state·customerKey 를 싣지 않는다. **검증에 실패해도 같은 주소로 보낸다** — 응답이 같아야 state 를 맞혀 보는
 * 쪽이 결과를 알 수 없고, 그 화면은 원 등록자 로그인으로 등록 상태를 다시 읽으므로 거절은 상태가 안 바뀐 것으로 보인다.
 * setupId 가 TSID 가 아니면 보낼 화면이 없어 400 이다. query 는 로그·트레이스에 남기지 않는다(`UnsubscribeTokenTraceFilter`).
 */
@RestController
class BillingReturnController(
    private val receiveBillingCallbackService: ReceiveBillingCallbackService,
    @Value("\${app.web.base-url}") private val webBaseUrl: String,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @RequestMapping(SUCCESS_PATH, method = [RequestMethod.GET, RequestMethod.POST])
    fun receiveBillingSuccess(
        @RequestParam(required = false) setupId: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) billingKey: String?,
        @RequestParam(required = false) customerKey: String?,
    ): ResponseEntity<Void> {
        val oversized = billingKey.longerThan(MAX_BILLING_KEY_LENGTH) || customerKey.longerThan(MAX_CUSTOMER_KEY_LENGTH)
        val command = ReceiveBillingCallbackCommand(
            requireSetupId(setupId),
            state.orEmpty(),
            BillingCallbackOutcome.SUCCESS,
            billingKey,
            customerKey,
            null,
        )
        return receive(command, oversized)
    }

    @RequestMapping(FAIL_PATH, method = [RequestMethod.GET, RequestMethod.POST])
    fun receiveBillingFail(
        @RequestParam(required = false) setupId: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) code: String?,
    ): ResponseEntity<Void> {
        val command = ReceiveBillingCallbackCommand(
            requireSetupId(setupId),
            state.orEmpty(),
            BillingCallbackOutcome.FAIL,
            null,
            null,
            code,
        )
        return receive(command, code.longerThan(MAX_CODE_LENGTH))
    }

    private fun requireSetupId(setupId: String?): String =
        setupId?.takeIf(TSID::isValid) ?: throw BillingCallbackRejectedException()

    /** 너무 긴 값·빈 state 는 저장소에 닿기 전에 거절하고, 거절도 같은 주소로 보낸다. */
    private fun receive(command: ReceiveBillingCallbackCommand, oversized: Boolean): ResponseEntity<Void> {
        if (oversized || command.state.isEmpty() || command.state.length > MAX_STATE_LENGTH) {
            log.info(
                "결제 카드 인증 callback 거절: setupId={}, outcome={}, reason=invalid_input",
                command.setupId,
                command.outcome,
            )
            return redirect(command.setupId)
        }
        try {
            receiveBillingCallbackService(command)
        } catch (e: BillingSetupNotFoundException) {
            rejected(command, e)
        } catch (e: BillingCallbackRejectedException) {
            rejected(command, e)
        }
        return redirect(command.setupId)
    }

    private fun rejected(command: ReceiveBillingCallbackCommand, e: Exception) = log.info(
        "결제 카드 인증 callback 거절: setupId={}, outcome={}, exception={}",
        command.setupId,
        command.outcome,
        e.javaClass.simpleName,
    )

    private fun redirect(setupId: String): ResponseEntity<Void> {
        val location = UriComponentsBuilder.fromUriString(webBaseUrl)
            .path("/billing/setups/{setupId}")
            .buildAndExpand(setupId)
            .toUri()
        return ResponseEntity.status(HttpStatus.SEE_OTHER)
            .location(location)
            .cacheControl(CacheControl.noStore())
            .header(REFERRER_POLICY, "no-referrer")
            .build()
    }

    private fun String?.longerThan(max: Int) = this != null && length > max

    companion object {
        const val SUCCESS_PATH = "/v1/billing/returns/success"
        const val FAIL_PATH = "/v1/billing/returns/fail"
        private const val REFERRER_POLICY = "Referrer-Policy"

        // state 는 256비트 base64url(43자). 나머지는 PG 값이 들어갈 여유를 둔 상한이다
        private const val MAX_STATE_LENGTH = 128
        private const val MAX_BILLING_KEY_LENGTH = 512
        private const val MAX_CUSTOMER_KEY_LENGTH = 300
        private const val MAX_CODE_LENGTH = 256
    }
}
