package com.heymoa.billing.application.exception

import com.heymoa.shared.domain.BaseException

/** 팀의 구독 처리(진행 중 등록·미정산 승인·수동 확인)가 있어 새 업무를 열지 않는다. */
class BillingInProgressException(message: String? = null) : BaseException(message)
