package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 결제 집행 대상(`billing.enforced-workspace-ids`)이 아닌 공간이다. */
class BillingNotAvailableException(message: String? = null) : BaseException(message)
