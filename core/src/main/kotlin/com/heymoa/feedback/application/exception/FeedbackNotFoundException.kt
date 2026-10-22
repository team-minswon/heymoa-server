package com.heymoa.feedback.application.exception

import com.heymoa.shared.domain.BaseException

/** 문의가 없거나, 운영자가 아닌 사람이 답변 등록을 불렀다. 운영자 API 의 존재를 숨기려고 둘을 가르지 않는다. */
class FeedbackNotFoundException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
