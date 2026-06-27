package com.realillust.apikey.application.exception

import com.realillust.common.domain.BaseException

class ApiKeyAuthenticationException(message: String = "API key authentication failed.") : BaseException(message)
