package com.heymoa.transcription.application.exception

import com.heymoa.common.domain.BaseException

/** 같은 사용자의 **다른 기기**가 리스를 쥐고 녹음 중이다. 빼앗으면 그쪽 녹음이 소리 없이 멈춘다. */
class SessionHeldByAnotherDeviceException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
