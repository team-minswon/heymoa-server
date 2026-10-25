package com.heymoa.notification.presentation.api.dto

import jakarta.validation.constraints.NotNull

/** `PUT /v1/notification-settings/marketing-email`. 광고성 정보(제품 소식·혜택 메일) 수신 동의 여부. */
data class UpdateMarketingConsentRequest(@field:NotNull val agreed: Boolean?)
