package com.heymoa.eventstream.application.exception

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater

class EventStreamCapacityExceededException(override val retryAfterSeconds: Int) :
    BaseException("지금은 연결이 많아 이벤트 스트림을 열 수 없습니다."),
    RetryLater
