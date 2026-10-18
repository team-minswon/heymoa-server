package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

/** 용어 사전의 개수 한도(워크스페이스 200개·프로젝트 100개)를 넘겨 더할 수 없다. */
class TermLimitExceededException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
