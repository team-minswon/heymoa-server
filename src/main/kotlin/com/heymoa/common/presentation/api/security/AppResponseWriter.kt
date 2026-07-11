package com.heymoa.common.presentation.api.security

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.stereotype.Component

@Component
class AppResponseWriter(private val objectMapper: ObjectMapper) {

    fun writeError(response: HttpServletResponse, errorType: AppErrorType) {
        val errorResponse = AppResponse.error(errorType)
        write(response, errorResponse, errorType.status)
    }

    fun <T> writeSuccess(response: HttpServletResponse, data: T, status: HttpStatus = HttpStatus.OK) {
        val successResponse = AppResponse.success(data)
        write(response, successResponse, status)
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
