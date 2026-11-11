package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 같은 requestKey 로 다른 본문을 보냈다. 같은 키·같은 본문만 같은 결과를 돌려준다. */
class BillingRequestKeyConflictException(message: String? = null) : BaseException(message)
