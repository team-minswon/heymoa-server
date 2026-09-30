package com.heymoa.agentchat.application.exception

import com.heymoa.common.domain.BaseException
import com.heymoa.common.domain.RetryLater

/**
 * 지금은 턴을 시작할 자리가 없다. **접수 전 거절이다** — 턴 행을 남기지 않고 `503` 을 준다.
 * 받아 놓고 풀 대기 30초 끝에 실패로 알리면 사용자는 더 늦게, 더 모호한 실패를 본다.
 */
class AgentChatBusyException(override val retryAfterSeconds: Int) :
    BaseException("지금 요청이 많아 답을 시작하지 못했습니다."),
    RetryLater
