package com.heymoa.auth.presentation.api.exception

import com.heymoa.common.domain.BaseException

class InvalidSignupOriginException : BaseException("가입 요청 Origin이 올바르지 않습니다.")
