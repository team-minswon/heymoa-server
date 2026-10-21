package com.heymoa.notification.application.exception

import com.heymoa.shared.domain.BaseException

/** 필수 종류이거나 제공하지 않는 채널이거나 다른 종류의 설정을 따르는 종류라 바꿀 수 없다. 화면은 이런 요청을 보내지 않는다. */
class NotificationPreferenceNotChangeableException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
