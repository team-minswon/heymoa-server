package com.heymoa.common.presentation.api

import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.common.presentation.api.response.AppErrorDetail
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater
import jakarta.servlet.http.HttpServletRequest
import org.apache.catalina.connector.ClientAbortException
import org.slf4j.LoggerFactory
import org.springframework.beans.TypeMismatchException
import org.springframework.context.i18n.LocaleContextHolder
import org.springframework.core.NestedExceptionUtils
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.dao.TransientDataAccessException
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.http.converter.HttpMessageNotWritableException
import org.springframework.validation.FieldError
import org.springframework.validation.method.ParameterErrors
import org.springframework.web.ErrorResponse
import org.springframework.web.ErrorResponseException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.HttpRequestMethodNotSupportedException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.ServletRequestBindingException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.async.AsyncRequestNotUsableException
import org.springframework.web.context.request.async.AsyncRequestTimeoutException
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import org.springframework.web.servlet.NoHandlerFoundException
import org.springframework.web.servlet.resource.NoResourceFoundException
import org.springframework.web.util.DisconnectedClientHelper
import java.util.Locale

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>> {
        val errorType = errorTypeOf(e)
        val status = errorType.status.value()
        val exception = e.javaClass.simpleName
        when {
            errorType == AppErrorType.INTERNAL_SERVER_ERROR ->
                log.error(
                    "업무 예외 매핑 실패: exception={}, status={}, method={}, uri={}",
                    exception,
                    status,
                    request.method,
                    request.requestURI,
                    e,
                )

            e.logsStackTrace ->
                log.warn(
                    "요청 거절: exception={}, causeException={}, status={}, method={}, uri={}",
                    exception,
                    e.cause?.javaClass?.simpleName,
                    status,
                    request.method,
                    request.requestURI,
                )

            errorType.status.is5xxServerError ->
                log.warn(
                    "요청 거절: exception={}, status={}, method={}, uri={}",
                    exception,
                    status,
                    request.method,
                    request.requestURI,
                )

            e is InvalidRefreshTokenException ->
                log.info(
                    "요청 거절: exception={}, reason={}, status={}, method={}, uri={}",
                    exception,
                    e.reason,
                    status,
                    request.method,
                    request.requestURI,
                )

            e is InvalidUnsubscribeTokenException ->
                log.info(
                    "요청 거절: exception={}, reason={}, status={}, method={}, uri={}",
                    exception,
                    e.reason,
                    status,
                    request.method,
                    request.requestURI,
                )

            else ->
                log.info(
                    "요청 거절: exception={}, status={}, method={}, uri={}",
                    exception,
                    status,
                    request.method,
                    request.requestURI,
                )
        }

        val response = when (e) {
            is AgentChatTurnInProgressException ->
                e.activeTurnId
                    ?.let { AppResponse.error(errorType, listOf(AppErrorDetail("activeTurnId", it))) }
                    ?: AppResponse.error(errorType)

            else -> AppResponse.error(errorType)
        }
        val headers = HttpHeaders()
        (e as? RetryLater)?.let { headers.set(HttpHeaders.RETRY_AFTER, it.retryAfterSeconds.toString()) }
        return ResponseEntity(response, headers, errorType.status)
    }

    /** 인터페이스(`ErrorResponse`)는 `@ExceptionHandler` 에 못 적어서 구현 클래스를 나열합니다. */
    @ExceptionHandler(
        HttpRequestMethodNotSupportedException::class,
        HttpMediaTypeNotSupportedException::class,
        HttpMediaTypeNotAcceptableException::class,
        ServletRequestBindingException::class,
        MethodArgumentNotValidException::class,
        NoResourceFoundException::class,
        NoHandlerFoundException::class,
        AsyncRequestTimeoutException::class,
        MaxUploadSizeExceededException::class,
        MissingServletRequestPartException::class,
        ErrorResponseException::class,
    )
    fun handleErrorResponse(e: Exception, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>> {
        val status = (e as ErrorResponse).statusCode
        logRejected(e, status, request)
        val errorType = AppErrorType.fromStatus(status)
        val details = fieldErrorsOf(e)
        val response = if (details.isEmpty()) AppResponse.error(errorType) else AppResponse.error(errorType, details)
        return ResponseEntity(response, status)
    }

    private fun fieldErrorsOf(e: Exception): List<AppErrorDetail> = when (e) {
        is MethodArgumentNotValidException ->
            e.bindingResult.fieldErrors.mapNotNull { detailOf(it) }

        is HandlerMethodValidationException ->
            e.parameterValidationResults.flatMap { result ->
                // 경로 변수에 제약이 붙은 메서드에서는 `@Valid` 본문 위반도 여기로 오고 실제 경로는 `ParameterErrors` 안에 있습니다. 파라미터 이름으로 덮으면 없는 칸을
                // 짚습니다
                if (result is ParameterErrors) {
                    result.fieldErrors.mapNotNull { detailOf(it) }
                } else {
                    val field = result.methodParameter.parameterName ?: return@flatMap emptyList()
                    result.resolvableErrors.mapNotNull { error ->
                        error.defaultMessage?.let { AppErrorDetail(field, it) }
                    }
                }
            }

        else -> emptyList()
    }.sortedWith(compareBy({ it.field }, { it.message }))

    @ExceptionHandler(
        HttpMessageNotReadableException::class,
        TypeMismatchException::class,
        MultipartException::class,
    )
    fun handleBadRequest(e: Exception, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>> {
        val errorType = AppErrorType.BAD_REQUEST
        logRejected(e, errorType.status, request)
        return ResponseEntity(AppResponse.error(errorType), errorType.status)
    }

    /** `TransientDataAccessException` 계층 아래라 이 핸들러가 더 구체적이어야 503 핸들러에 먹히지 않습니다. */
    @ExceptionHandler(OptimisticLockingFailureException::class)
    fun handleConflict(
        e: OptimisticLockingFailureException,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        val errorType = AppErrorType.CONFLICT
        logRejected(e, errorType.status, request, warn = true)
        return ResponseEntity(AppResponse.error(errorType), errorType.status)
    }

    @ExceptionHandler(TransientDataAccessException::class)
    fun handleTransient(
        e: TransientDataAccessException,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        val errorType = AppErrorType.SERVICE_UNAVAILABLE
        logRejected(e, errorType.status, request)
        return ResponseEntity(AppResponse.error(errorType), errorType.status)
    }

    /**
     * 스프링 헬퍼는 사슬 어디에든 `EOFException` 이름이 있으면 끊김으로 쳐서, SDK 예외가 감싼 서버 쪽 실패까지 끊김으로 접습니다.
     * 그래서 끊김 전용 타입이거나 맨 아래 원인이 끊김 문구일 때만 받습니다.
     */
    private fun isClientDisconnect(e: Throwable): Boolean {
        if (!DisconnectedClientHelper.isClientDisconnectedException(e)) return false
        if (e is ClientAbortException || e is AsyncRequestNotUsableException) return true
        val cause = NestedExceptionUtils.getMostSpecificCause(e).message?.lowercase() ?: return false
        return DISCONNECT_PHRASES.any { it in cause }
    }

    /** `@ModelAttribute` 의 타입 변환 실패는 `ValidationMessages` 를 안 타고 스프링 기본 영어 문장(내부 타입명 포함)이 와서 우리 문장으로 갈음합니다. */
    private fun detailOf(error: FieldError): AppErrorDetail? = when {
        error.codes?.any { it.startsWith(TYPE_MISMATCH_CODE) } == true ->
            AppErrorDetail(error.field, typeMismatchMessage())

        else -> error.defaultMessage?.let { AppErrorDetail(error.field, it) }
    }

    private fun typeMismatchMessage(): String =
        if (LocaleContextHolder.getLocale().language == Locale.ENGLISH.language) {
            "The format isn't valid."
        } else {
            "형식이 올바르지 않습니다."
        }

    private fun logRejected(
        e: Exception,
        status: HttpStatusCode,
        request: HttpServletRequest,
        warn: Boolean = status.is5xxServerError,
    ) {
        val message = "요청 거절: exception={}, status={}, method={}, uri={}"
        if (warn) {
            log.warn(message, e.javaClass.simpleName, status.value(), request.method, request.requestURI)
        } else {
            log.info(message, e.javaClass.simpleName, status.value(), request.method, request.requestURI)
        }
    }

    /**
     * 끊김은 응답 형식마다 껍데기가 다릅니다(SSE 는 `AsyncRequestNotUsableException`, JSON 은 Jackson 3·Spring 7 이 두 겹 감싼
     * `HttpMessageNotWritableException`, 바이트는 Tomcat `ClientAbortException`). 그래서 맨 앞에서 `DisconnectedClientHelper` 로 한
     * 번만 가릅니다.
     * `null` 을 돌려주면 스프링이 응답을 처리된 것으로 봐 죽은 소켓에 다시 쓰지 않습니다. `AsyncRequestNotUsableException` 은 끊김 말고도 던져져 원인을 봅니다.
     */
    @ExceptionHandler(Exception::class)
    fun handleException(e: Exception, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>>? {
        if (e is AsyncRequestNotUsableException) {
            val cause = e.cause
            if (cause != null && DisconnectedClientHelper.isClientDisconnectedException(cause)) {
                logDisconnected(cause, request)
            } else {
                log.warn(
                    "비동기 응답 쓰기 실패: exception={}, causeException={}, method={}, uri={}",
                    e.javaClass.simpleName,
                    cause?.javaClass?.simpleName,
                    request.method,
                    request.requestURI,
                )
            }
            return null
        }
        if (isClientDisconnect(e)) {
            logDisconnected(e, request)
            return null
        }
        val errorType = AppErrorType.INTERNAL_SERVER_ERROR
        val message = if (e is HttpMessageNotWritableException) {
            "응답 직렬화 실패: exception={}, status={}, method={}, uri={}"
        } else {
            "요청 처리 실패: exception={}, status={}, method={}, uri={}"
        }
        log.error(message, e.javaClass.simpleName, errorType.status.value(), request.method, request.requestURI, e)

        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    private fun logDisconnected(e: Throwable, request: HttpServletRequest) {
        val cause = NestedExceptionUtils.getMostSpecificCause(e).message?.lowercase().orEmpty()
        val reason = DISCONNECT_PHRASES.firstOrNull { it in cause }?.replace(' ', '_') ?: "unknown"
        log.info("클라이언트 연결 끊김 무시: reason={}, method={}, uri={}", reason, request.method, request.requestURI)
    }

    private companion object {
        /** `DisconnectedClientHelper.EXCEPTION_PHRASES` 와 같습니다. 그쪽이 private 이라 가져다 쓸 수 없습니다. */
        val DISCONNECT_PHRASES = listOf("broken pipe", "connection reset by peer")

        /** 스프링이 바인딩 실패에 붙이는 코드. `typeMismatch.<객체>.<필드>` 처럼 접두어로 옵니다. */
        const val TYPE_MISMATCH_CODE = "typeMismatch"
    }
}
