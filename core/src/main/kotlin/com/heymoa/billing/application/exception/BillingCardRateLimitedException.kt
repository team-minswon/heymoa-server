package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

class BillingCardRateLimitedException(message: String? = null) : BaseException(message)
