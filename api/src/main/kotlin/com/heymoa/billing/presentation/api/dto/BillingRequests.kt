package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.domain.SetupPurpose
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/**
 * 주문서 동의 뒤 카드 등록을 연다. 금액·provider 는 받지 않는다 — 서버가 상품 버전으로 금액을, 설정으로 PG 를 정한다.
 * [requestKey] 는 화면이 명령마다 새로 만드는 키다. 같은 키·같은 본문은 같은 등록을 돌려준다.
 */
data class CreateBillingSetupRequest(
    val purpose: SetupPurpose,
    @field:NotBlank @field:Size(max = MAX_VERSION_LENGTH) val expectedProductVersion: String,
    @field:NotBlank @field:Size(max = MAX_VERSION_LENGTH) val agreementVersion: String,
    @field:NotBlank @field:Size(max = MAX_REQUEST_KEY_LENGTH) val requestKey: String,
) {
    companion object {
        /** `billing_commands.request_key` 가 VARCHAR(100) 이다. */
        const val MAX_REQUEST_KEY_LENGTH = 100
        const val MAX_VERSION_LENGTH = 64
    }
}

/** 확정 거절 뒤 같은 cycle 의 재결제. 화면이 본 실패 시도·root 버전·수단 버전을 보내고, 금액은 cycle 이 정한다. */
data class RetryBillingPaymentRequest(
    @field:NotBlank @field:Size(max = CreateBillingSetupRequest.MAX_REQUEST_KEY_LENGTH) val requestKey: String,
    @field:NotBlank val expectedFailedAttemptId: String,
    @field:Min(0) val expectedVersion: Long,
    @field:Min(0) val methodVersion: Long,
)
