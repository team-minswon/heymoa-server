package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 이 공간의 결제 수단이 아니거나 없다. 남의 공간 카드를 드러내지 않게 404 로 묶는다(등록·결제와 같다). */
class BillingPaymentMethodNotFoundException(message: String? = null) : BaseException(message)
