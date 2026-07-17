package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

class EmailAlreadyRegisteredException : BaseException("이미 다른 로그인 계정으로 가입된 이메일입니다.")
