package com.realillust.webhook.application.exception

import com.realillust.common.domain.BaseException

class WebhookEndpointNotFoundException(message: String = "웹훅 엔드포인트를 찾을 수 없습니다.") : BaseException(message)
