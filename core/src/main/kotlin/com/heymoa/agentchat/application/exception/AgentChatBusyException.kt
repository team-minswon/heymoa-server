package com.heymoa.agentchat.application.exception

import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater

class AgentChatBusyException(override val retryAfterSeconds: Int) :
    BaseException("지금 요청이 많아 답을 시작하지 못했습니다."),
    RetryLater
