package com.heymoa.outbox.application

import com.heymoa.common.domain.BaseException

/**
 * 디스패처가 가리킨 논리 큐가 설정에 없다. **재시도해도 같은 답**이라 아웃박스가 곧바로 격리한다 --
 * 설정이 빠진 것이지 일시 장애가 아니다.
 */
class UnknownDestinationException(message: String) : BaseException(message)
