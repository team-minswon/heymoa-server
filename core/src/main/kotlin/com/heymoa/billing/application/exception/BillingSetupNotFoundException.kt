package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 등록이 없거나 부른 사람의 것이 아니다. 남의 등록은 있다는 사실도 알리지 않는다. */
class BillingSetupNotFoundException(message: String? = null) : BaseException(message)
