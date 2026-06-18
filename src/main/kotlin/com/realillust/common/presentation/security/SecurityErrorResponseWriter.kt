package com.realillust.common.presentation.security

import com.realillust.common.presentation.response.AppErrorType
import com.realillust.common.presentation.response.AppResponse
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class SecurityErrorResponseWriter(
    private val objectMapper: ObjectMapper,
) {

    fun write(
        response: HttpServletResponse,
        errorType: AppErrorType,
    ) {
        response.status = errorType.status.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.characterEncoding = Charsets.UTF_8.name()
        objectMapper.writeValue(response.writer, AppResponse.error(errorType))
    }
}
