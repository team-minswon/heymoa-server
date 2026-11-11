package com.heymoa.billing.infra

import com.heymoa.billing.application.StartRegistrationRequest
import org.springframework.web.util.UriComponentsBuilder

/**
 * 카드 등록 뒤 PG 가 브라우저를 돌려보낼 이 서버의 callback 주소. provider 가 달라도 callback intake 는 하나라
 * (`BillingReturnController` 의 `/v1/billing/returns/success|fail`) 모든 어댑터가 이것으로 조립합니다.
 * setupId·state 원문은 URI 변수로 넣어 엄격하게 인코딩합니다 — 바깥 인증 페이지 query 를 깨지 않게.
 */
object BillingCallbackUrls {
    const val SUCCESS_PATH = "/v1/billing/returns/success"
    const val FAIL_PATH = "/v1/billing/returns/fail"

    fun success(apiBaseUrl: String, request: StartRegistrationRequest): String = url(apiBaseUrl, SUCCESS_PATH, request)

    fun fail(apiBaseUrl: String, request: StartRegistrationRequest): String = url(apiBaseUrl, FAIL_PATH, request)

    private fun url(apiBaseUrl: String, path: String, request: StartRegistrationRequest): String =
        UriComponentsBuilder.fromUriString(apiBaseUrl)
            .path(path)
            .queryParam("setupId", "{setupId}")
            .queryParam("state", "{state}")
            .encode()
            .buildAndExpand(mapOf("setupId" to request.setupId, "state" to request.state.reveal()))
            .toUriString()
}
