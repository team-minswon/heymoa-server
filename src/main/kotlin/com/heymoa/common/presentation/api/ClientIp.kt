package com.heymoa.common.presentation.api

import jakarta.servlet.http.HttpServletRequest

/**
 * 요청의 클라이언트 IP 입니다. **헤더를 직접 읽지 않습니다.**
 *
 * 프록시 뒤라 `X-Forwarded-For` 가 진실을 들고 오지만, 어느 항목을 믿을지는 앱이 정할 일이
 * 아닙니다. 첫 항목을 믿던 시절엔 클라이언트가 그 헤더를 붙여 보내면 프록시가 진짜 주소를
 * **뒤에** 덧붙이므로 첫 항목이 위조값이었습니다. 신뢰 프록시를 오른쪽부터 떼고 남는 주소를
 * `remoteAddr` 에 넣는 일은 톰캣 `RemoteIpValve` 가 합니다 -- `application.yml` 의
 * `server.forward-headers-strategy` 가 켜고, `AuthControllerApiTest` 가 위조 헤더로 확인합니다.
 *
 * AuthController · OAuth2AuthenticationSuccessHandler · MdcRequestFilter 가 같이 씁니다.
 */
fun clientIpOf(request: HttpServletRequest): String = request.remoteAddr
