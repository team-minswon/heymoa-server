package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 이 공간의 결제가 아니거나 없다. 남의 공간 거래를 드러내지 않게 404 로 묶는다. */
class BillingPaymentNotFoundException(message: String? = null) : BaseException(message)
