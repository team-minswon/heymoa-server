package com.heymoa.agentchat.presentation.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

/** 지금 도는 요청입니다. 가드([AgentApiAspect])와 항목별 실행([AgentWriteRunner])이 같은 요청 속성을 나눠 씁니다. */
internal fun currentRequest(): HttpServletRequest =
    (RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes).request
