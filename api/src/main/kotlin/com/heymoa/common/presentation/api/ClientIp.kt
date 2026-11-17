package com.heymoa.common.presentation.api

import jakarta.servlet.http.HttpServletRequest

/**
 * `X-Forwarded-For` 를 직접 읽지 않습니다. 프록시는 클라이언트가 붙여 보낸 값 뒤에 진짜 주소를 덧붙여 첫 항목은 위조될 수 있습니다.
 * 신뢰 프록시를 떼고 `remoteAddr` 에 넣는 일은 톰캣 `RemoteIpValve`(`server.forward-headers-strategy`)가 합니다.
 */
fun clientIpOf(request: HttpServletRequest): String = request.remoteAddr
