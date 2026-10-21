package com.heymoa.common.presentation.api.security

import com.heymoa.common.presentation.api.ApiLocaleResolver
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class AppResponseWriter(private val objectMapper: ObjectMapper) {

    /** 필터는 DispatcherServlet 밖이라 요청에서 언어를 직접 정한다(PRO-65). */
    fun writeError(request: HttpServletRequest, response: HttpServletResponse, errorType: AppErrorType) {
        val errorResponse = AppResponse.error(errorType, ApiLocaleResolver.of(request))
        write(response, errorResponse, errorType.status)
    }

    private fun <T> write(response: HttpServletResponse, body: AppResponse<T>, status: HttpStatus) {
        val json = objectMapper.writeValueAsBytes(body)
        response.status = status.value()
        response.contentType = MediaType.APPLICATION_JSON_VALUE
        response.setContentLength(json.size)
        response.outputStream.write(json)
        response.outputStream.flush()
    }
}
