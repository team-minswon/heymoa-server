package com.heymoa.transcription.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 이 전사 세션의 오디오를 보내는 기기의 주인이 아니다.
 *
 * **STOMP 경로 전용이다.** 회의 시작자로 REST 를 막던 자리들이 전부 사라져서, 남은 제약은
 * 「남의 마이크는 못 끈다」 하나뿐이고 그것은 소켓에서만 판정된다. REST 코드와 한 벌로 묶지
 * 않는 이유는 그 둘이 다시 갈라질 때 조용하기 때문이다.
 */
class NotSessionOwnerException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause)
