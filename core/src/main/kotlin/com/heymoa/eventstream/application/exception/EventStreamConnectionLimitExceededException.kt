package com.heymoa.eventstream.application.exception

import com.heymoa.shared.domain.BaseException

class EventStreamConnectionLimitExceededException : BaseException("이벤트 스트림 연결이 너무 많습니다.")
