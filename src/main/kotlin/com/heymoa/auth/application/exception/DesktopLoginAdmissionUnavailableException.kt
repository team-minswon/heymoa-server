package com.heymoa.auth.application.exception

import com.heymoa.common.domain.BaseException

class DesktopLoginAdmissionUnavailableException(cause: Throwable) :
    BaseException("데스크톱 로그인 유입 제한 저장소가 응답하지 않습니다.", cause)
