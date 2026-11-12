package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 카드 제출 시도가 사용자 또는 공간 상한을 넘었다. PG 를 부르지 않고 등록 상태도 그대로다. */
class BillingCardRateLimitedException(message: String? = null) : BaseException(message)
