package com.realillust.common.presentation

import com.realillust.auth.domain.exception.RefreshTokenExpiredException
import com.realillust.auth.domain.exception.RefreshTokenMissingException
import com.realillust.auth.domain.exception.RefreshTokenReusedException
import com.realillust.auth.domain.exception.RefreshTokenRevokedException
import com.realillust.common.domain.BaseException
import com.realillust.common.presentation.response.AppErrorType
import com.realillust.common.presentation.response.AppResponse
import com.realillust.auth.domain.exception.AuthException
import com.realillust.auth.presentation.AuthCookieWriter
import com.realillust.user.domain.exception.UserNotFoundException
import jakarta.servlet.http.HttpServletResponse
import org.slf4j.LoggerFactory
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler(
    private val authCookieWriter: AuthCookieWriter,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(AuthException::class)
    fun handleAuthException(e: AuthException, response: HttpServletResponse): ResponseEntity<AppResponse<Unit>> {
        log.warn("AuthException: {}", e.message, e)

        response.addHeader(HttpHeaders.SET_COOKIE, authCookieWriter.createExpiredRefreshTokenCookie().toString())

        val errorType = when (e) {
            is RefreshTokenMissingException -> AppErrorType.REFRESH_TOKEN_MISSING
            is RefreshTokenExpiredException -> AppErrorType.REFRESH_TOKEN_EXPIRED
            is RefreshTokenRevokedException -> AppErrorType.REFRESH_TOKEN_REVOKED
            is RefreshTokenReusedException -> AppErrorType.REFRESH_TOKEN_REUSED
        }
        val appResponse = AppResponse.error(errorType)
        return ResponseEntity(appResponse, errorType.status)
    }

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException): ResponseEntity<AppResponse<Unit>> {
        log.warn("BaseException: {}", e.message, e)

        val errorType = when (e) {
            // user
            is UserNotFoundException -> AppErrorType.USER_NOT_FOUND
            else -> AppErrorType.BAD_REQUEST
        }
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
