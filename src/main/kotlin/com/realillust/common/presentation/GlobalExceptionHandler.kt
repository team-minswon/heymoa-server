package com.realillust.common.presentation

import com.realillust.common.domain.BaseException
import com.realillust.common.presentation.response.AppErrorType
import com.realillust.common.presentation.response.AppResponse
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException): ResponseEntity<AppResponse<Unit>> {
        log.warn("BaseException: {}", e.message, e)
        val errorType = AppErrorType.BAD_REQUEST
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleMethodArgumentNotValidException(e: MethodArgumentNotValidException): ResponseEntity<AppResponse<Unit>> {
        log.warn("ValidationException: {}", e.message, e)
        val errorType = AppErrorType.BAD_REQUEST
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(Exception::class)
    fun handleException(e: Exception): ResponseEntity<AppResponse<Unit>> {
        log.error("Exception: {}", e.message, e)
        val errorType = AppErrorType.INTERNAL_SERVER_ERROR
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }
}
