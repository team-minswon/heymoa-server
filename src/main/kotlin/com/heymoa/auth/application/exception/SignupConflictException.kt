package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

class SignupConflictException : BaseException("가입 정보가 이미 생성되었습니다.")
