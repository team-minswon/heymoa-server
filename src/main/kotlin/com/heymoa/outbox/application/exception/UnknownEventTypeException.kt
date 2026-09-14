package com.heymoa.outbox.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 이 인스턴스가 모르는 이벤트 종류를 받았다. **삼키지 않는다** -- 배포 중이면 새 인스턴스가
 * 집고, 아무도 못 집으면 재배달 상한을 넘겨 DLQ 로 가서 사람이 본다.
 */
class UnknownEventTypeException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
