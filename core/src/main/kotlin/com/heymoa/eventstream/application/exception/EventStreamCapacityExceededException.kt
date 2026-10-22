package com.heymoa.eventstream.application.exception

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater

/**
 * 이 인스턴스의 이벤트 스트림 연결 상한이 찼다 (APP-1331). 잠시 뒤 다시 붙으면 다른 인스턴스로 갈 수 있고, 그동안 화면은
 * 지금 간격의 폴링으로 돈다.
 */
class EventStreamCapacityExceededException(override val retryAfterSeconds: Int) :
    BaseException("지금은 연결이 많아 이벤트 스트림을 열 수 없습니다."),
    RetryLater
