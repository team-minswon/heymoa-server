package com.heymoa.webhook.application.exception

import com.heymoa.common.domain.BaseException

class WebhookDeliveryInvalidFilterException(message: String = "웹훅 delivery 필터가 올바르지 않습니다.") : BaseException(message)
