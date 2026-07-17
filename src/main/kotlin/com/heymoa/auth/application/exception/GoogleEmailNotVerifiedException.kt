package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

class GoogleEmailNotVerifiedException : BaseException("Google에서 확인된 이메일이 필요합니다.")
