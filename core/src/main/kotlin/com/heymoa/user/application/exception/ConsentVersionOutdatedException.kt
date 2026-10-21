package com.heymoa.user.application.exception

import com.heymoa.shared.domain.BaseException

/** 보낸 문서 버전이 지금 버전이 아니다. 화면이 동의를 받는 사이 문서가 바뀌었다 — 내 정보를 다시 읽고 다시 동의를 받는다. */
class ConsentVersionOutdatedException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
