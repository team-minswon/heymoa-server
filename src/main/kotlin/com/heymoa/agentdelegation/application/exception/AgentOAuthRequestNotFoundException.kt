package com.heymoa.agentdelegation.application.exception

import com.heymoa.common.domain.BaseException

/**
 * 동의를 기다리는 외부 에이전트 인가 요청이 없다(APP-886). 없는 요청·이미 끝난 요청·다른 사람의 요청을 가르지 않는다 —
 * 가르면 남의 진행 중 요청이 있는지, 어떤 에이전트인지 드러난다.
 */
class AgentOAuthRequestNotFoundException(message: String? = null, cause: Throwable? = null) :
    BaseException(message, cause)
