package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 환불을 받는 조건(결제 뒤 기간·그 기간의 사용량) 밖이다. 화면은 환불 대신 해지 예약을 안내한다. */
class BillingRefundNotAllowedException(message: String? = null) : BaseException(message)
