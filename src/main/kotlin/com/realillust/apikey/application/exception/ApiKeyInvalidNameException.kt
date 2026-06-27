package com.realillust.apikey.application.exception

import com.realillust.common.domain.BaseException

class ApiKeyInvalidNameException(message: String = "API key name is invalid.") : BaseException(message)
