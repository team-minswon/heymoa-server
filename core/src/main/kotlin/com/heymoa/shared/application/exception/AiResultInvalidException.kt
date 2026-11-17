package com.heymoa.shared.application.exception

import com.heymoa.shared.domain.BaseException

class AiResultInvalidException(
    val analysisRequestId: String,
    val rules: List<Enum<*>> = emptyList(),
    val fields: List<String> = emptyList(),
) : BaseException("analysisRequestId=$analysisRequestId, rules=$rules, fields=$fields")
