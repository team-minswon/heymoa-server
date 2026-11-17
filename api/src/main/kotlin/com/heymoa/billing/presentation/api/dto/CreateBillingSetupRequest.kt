package com.heymoa.billing.presentation.api.dto

import com.heymoa.billing.domain.SetupPurpose
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

/** [requestKey] 는 화면이 명령마다 새로 만드는 키입니다. 같은 키·같은 본문은 같은 등록을 돌려줍니다. */
data class CreateBillingSetupRequest(
    val purpose: SetupPurpose,
    @field:NotBlank @field:Size(max = MAX_VERSION_LENGTH) val expectedProductVersion: String,
    @field:NotBlank @field:Size(max = MAX_VERSION_LENGTH) val agreementVersion: String,
    @field:NotBlank @field:Size(max = MAX_REQUEST_KEY_LENGTH) val requestKey: String,
) {
    companion object {
        const val MAX_REQUEST_KEY_LENGTH = 100
        const val MAX_VERSION_LENGTH = 64
    }
}
