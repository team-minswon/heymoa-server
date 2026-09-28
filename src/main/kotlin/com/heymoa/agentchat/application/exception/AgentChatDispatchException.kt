package com.heymoa.agentchat.application.exception

import com.heymoa.agentchat.domain.TurnFailureCode

/**
 * ai 가 턴 시작·재개 요청을 `202` 로 받지 못했다.
 *
 * [failureCode]를 던지는 쪽이 정한다. 호출부가 메시지 문자열로 원인을 되짚으면 문구를
 * 손보는 순간 「다시 시도」 버튼이 조용히 잘못 그려진다.
 *
 * 4xx는 같은 요청을 다시 보내도 또 거절되고([TurnFailureCode.UPSTREAM_REJECTED]), 5xx와 연결 실패는
 * 다시 눌러 볼 만하다.
 */
class AgentChatDispatchException(
    message: String? = null,
    cause: Throwable? = null,
    val failureCode: TurnFailureCode = TurnFailureCode.UPSTREAM_ERROR,
) : RuntimeException(message, cause)
