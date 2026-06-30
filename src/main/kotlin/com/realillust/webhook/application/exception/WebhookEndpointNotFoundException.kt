package com.realillust.webhook.application.exception

import com.realillust.common.domain.BaseException

class WebhookEndpointNotFoundException(message: String = "Webhook endpoint not found.") : BaseException(message)
