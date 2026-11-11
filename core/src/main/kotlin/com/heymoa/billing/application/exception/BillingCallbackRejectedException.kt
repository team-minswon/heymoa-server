package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 공개 callback 의 값이 등록과 맞지 않는다(customerKey 불일치·필수 값 누락). */
class BillingCallbackRejectedException(message: String? = null) : BaseException(message)
