package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 살아 있는 구독(해지 예약 없는 ACTIVE·PAST_DUE)이 쓰는 유일한 카드라 지우지 않는다. 화면은 해지 예약이나 카드 교체를 안내한다. */
class BillingMethodInUseException(message: String? = null) : BaseException(message)
