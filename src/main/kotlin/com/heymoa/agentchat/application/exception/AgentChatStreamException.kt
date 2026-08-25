package com.heymoa.agentchat.application.exception

import com.heymoa.agentchat.domain.TurnFailureCode

/**
 * AI SSE 스트림이 비정상 종료됐다.
 *
 * [failureCode]를 **던지는 쪽이 정한다.** 호출부가 메시지 문자열로 원인을 되짚으면 문구를
 * 손보는 순간 「다시 시도」 버튼이 조용히 잘못 그려진다 — 그 어긋남은 아무 테스트도 안 잡는다.
 *
 * 가르는 근거가 하나 있다: **스트림이 열리기 전에 상태 코드를 받았는가.** 4xx는 같은 요청을
 * 다시 보내도 또 거절되고([TurnFailureCode.UPSTREAM_REJECTED]), 5xx와 중간 끊김은 다시 눌러
 * 볼 만하다.
 */
class AgentChatStreamException(
    message: String? = null,
    cause: Throwable? = null,
    val failureCode: TurnFailureCode = TurnFailureCode.UPSTREAM_ERROR,
) : RuntimeException(message, cause)
