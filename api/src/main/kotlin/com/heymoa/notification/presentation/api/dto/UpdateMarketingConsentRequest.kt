package com.heymoa.notification.presentation.api.dto

import jakarta.validation.constraints.NotNull

data class UpdateMarketingConsentRequest(@field:NotNull val agreed: Boolean?)
