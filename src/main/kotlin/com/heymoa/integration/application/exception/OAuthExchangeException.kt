package com.heymoa.integration.application.exception

import com.heymoa.shared.domain.BaseException

class OAuthExchangeException(message: String? = null, cause: Throwable? = null) : BaseException(message, cause) {
    // 외부 토큰 엔드포인트(Linear·GitHub)가 타임아웃·5xx를 낼 때 RestClientException을 안고
    // 올라옵니다. HTTP 상태와 호출 위치는 그 스택에만 있습니다.
    override val logsStackTrace: Boolean get() = true
}
