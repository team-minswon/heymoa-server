package com.heymoa.auth.application.exception

import com.heymoa.shared.domain.BaseException

/** 탈퇴한 사용자에게 세션을 발급하려 했다(APP-1378). 탈퇴가 로그인 수단을 지우므로 정상 흐름에서는 오지 않는다. */
class DeletedUserException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
