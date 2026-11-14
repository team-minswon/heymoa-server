package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 화면이 확인한 상품·동의·버전·시도가 서버의 현재 값과 다르다. 다시 읽고 시도한다. */
class BillingStateChangedException(message: String? = null) : BaseException(message)
