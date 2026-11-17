package com.heymoa.agentchat.presentation.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes

internal fun currentRequest(): HttpServletRequest =
    (RequestContextHolder.currentRequestAttributes() as ServletRequestAttributes).request
