package com.realillust.apikey.application.exception

import com.realillust.common.domain.BaseException

class ApiKeyNotFoundException(message: String = "API key not found.") : BaseException(message)
