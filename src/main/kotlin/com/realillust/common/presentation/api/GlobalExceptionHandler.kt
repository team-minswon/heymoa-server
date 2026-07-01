package com.realillust.common.presentation.api

import com.realillust.analysis.application.exception.AnalysisNotFoundException
import com.realillust.analysis.application.exception.QuotaExceededException
import com.realillust.analysis.application.exception.RateLimitExceededException
import com.realillust.apikey.application.exception.ApiKeyAuthenticationException
import com.realillust.apikey.application.exception.ApiKeyInvalidNameException
import com.realillust.apikey.application.exception.ApiKeyNotFoundException
import com.realillust.auth.application.exception.RefreshTokenExpiredException
import com.realillust.auth.application.exception.RefreshTokenMissingException
import com.realillust.auth.application.exception.RefreshTokenRevokedException
import com.realillust.common.domain.BaseException
import com.realillust.common.presentation.api.response.AppErrorType
import com.realillust.common.presentation.api.response.AppResponse
import com.realillust.idempotency.application.exception.IdempotencyConflictException
import com.realillust.idempotency.application.exception.IdempotencyInProgressException
import com.realillust.idempotency.application.exception.IdempotencyInvalidKeyException
import com.realillust.idempotency.presentation.api.IdempotencyRequestAttributes
import com.realillust.onboarding.application.exception.OnboardingAlreadyCompletedException
import com.realillust.onboarding.application.exception.OnboardingRequiredException
import com.realillust.organization.application.exception.OrganizationForbiddenException
import com.realillust.organization.application.exception.OrganizationNotFoundException
import com.realillust.user.application.exception.UserNotFoundException
import com.realillust.webhook.application.exception.WebhookEndpointNotFoundException
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException): ResponseEntity<AppResponse<Unit>> {
        log.warn("BaseException: {}", e.message, e)

        val errorType = when (e) {
            // user
            is UserNotFoundException -> AppErrorType.USER_NOT_FOUND

            // auth
            is RefreshTokenMissingException -> AppErrorType.REFRESH_TOKEN_MISSING

            is RefreshTokenExpiredException -> AppErrorType.REFRESH_TOKEN_EXPIRED

            is RefreshTokenRevokedException -> AppErrorType.REFRESH_TOKEN_REVOKED

            // onboarding
            is OnboardingAlreadyCompletedException -> AppErrorType.ONBOARDING_ALREADY_COMPLETED

            is OnboardingRequiredException -> AppErrorType.ONBOARDING_REQUIRED

            // organization
            is OrganizationNotFoundException -> AppErrorType.NOT_FOUND

            is OrganizationForbiddenException -> AppErrorType.FORBIDDEN

            // api key
            is ApiKeyNotFoundException -> AppErrorType.API_KEY_NOT_FOUND

            is ApiKeyInvalidNameException -> AppErrorType.API_KEY_INVALID_NAME

            is ApiKeyAuthenticationException -> AppErrorType.API_KEY_AUTHENTICATION_FAILED

            // analysis
            is RateLimitExceededException -> AppErrorType.RATE_LIMIT_EXCEEDED

            is QuotaExceededException -> AppErrorType.QUOTA_EXCEEDED

            is AnalysisNotFoundException -> AppErrorType.ANALYSIS_NOT_FOUND

            is IdempotencyConflictException -> AppErrorType.IDEMPOTENCY_CONFLICT

            is IdempotencyInProgressException -> AppErrorType.IDEMPOTENCY_IN_PROGRESS

            is IdempotencyInvalidKeyException -> AppErrorType.IDEMPOTENCY_INVALID_KEY

            // webhook
            is WebhookEndpointNotFoundException -> AppErrorType.WEBHOOK_NOT_FOUND

            else -> AppErrorType.BAD_REQUEST
        }
        val response = AppResponse.Companion.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleMethodArgumentNotValidException(
        e: MethodArgumentNotValidException,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        request.setAttribute(IdempotencyRequestAttributes.SKIP_PERSIST, true)
        log.warn("ValidationException: {}", e.message, e)

        val errorType = AppErrorType.BAD_REQUEST
        val response = AppResponse.Companion.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadableException(
        e: HttpMessageNotReadableException,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        request.setAttribute(IdempotencyRequestAttributes.SKIP_PERSIST, true)
        log.warn("HttpMessageNotReadableException: {}", e.message, e)

        val errorType = AppErrorType.BAD_REQUEST
        val response = AppResponse.Companion.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(Exception::class)
    fun handleException(e: Exception): ResponseEntity<AppResponse<Unit>> {
        log.error("Exception: {}", e.message, e)

        val errorType = AppErrorType.INTERNAL_SERVER_ERROR
        val response = AppResponse.Companion.error(errorType)
        return ResponseEntity(response, errorType.status)
    }
}
