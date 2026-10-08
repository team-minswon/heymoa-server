package com.heymoa.agentdelegation.application.exception

import com.heymoa.shared.domain.BaseException

/** 없는 위임과 남의 위임을 가르지 않는다 — 가르면 남의 위임 ID 가 있는지 알 수 있다. */
class AgentDelegationNotFoundException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
