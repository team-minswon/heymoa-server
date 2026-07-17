package com.heymoa.common.presentation.api

import com.heymoa.auth.application.exception.ConsumedSignupTicketException
import com.heymoa.auth.application.exception.EmailAlreadyRegisteredException
import com.heymoa.auth.application.exception.ExpiredSignupTicketException
import com.heymoa.auth.application.exception.GoogleEmailNotVerifiedException
import com.heymoa.auth.application.exception.InvalidSignupTicketException
import com.heymoa.auth.application.exception.SignupConflictException
import com.heymoa.auth.application.exception.SignupTicketRequiredException
import com.heymoa.auth.presentation.api.exception.InvalidSignupOriginException
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.resource.NoResourceFoundException

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException): ResponseEntity<AppResponse<Unit>> {
        log.warn("BaseException: {}", e.message, e)

        val errorType = when (e) {
            is GoogleEmailNotVerifiedException -> AppErrorType.GOOGLE_EMAIL_NOT_VERIFIED
            is EmailAlreadyRegisteredException -> AppErrorType.EMAIL_ALREADY_REGISTERED
            is SignupTicketRequiredException -> AppErrorType.SIGNUP_TICKET_REQUIRED
            is InvalidSignupTicketException -> AppErrorType.INVALID_SIGNUP_TICKET
            is ExpiredSignupTicketException -> AppErrorType.SIGNUP_TICKET_EXPIRED
            is ConsumedSignupTicketException -> AppErrorType.SIGNUP_TICKET_ALREADY_CONSUMED
            is SignupConflictException -> AppErrorType.SIGNUP_CONFLICT
            is InvalidSignupOriginException -> AppErrorType.FORBIDDEN
            is UserNotFoundException -> AppErrorType.USER_NOT_FOUND
            is WorkspaceNotFoundException -> AppErrorType.WORKSPACE_NOT_FOUND
            is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED
            is ProjectNotFoundException -> AppErrorType.PROJECT_NOT_FOUND
            is ProjectHasNotesException -> AppErrorType.PROJECT_HAS_NOTES
            is NoteNotFoundException -> AppErrorType.NOTE_NOT_FOUND
            is TranscriptionSessionNotFoundException -> AppErrorType.TRANSCRIPTION_SESSION_NOT_FOUND
            is ActiveTranscriptionSessionException -> AppErrorType.ACTIVE_TRANSCRIPTION_SESSION
            else -> AppErrorType.BAD_REQUEST
        }
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleMethodArgumentNotValidException(e: MethodArgumentNotValidException): ResponseEntity<AppResponse<Unit>> {
        log.warn("MethodArgumentNotValidException: {}", e.message)
        val response = AppResponse.error(AppErrorType.BAD_REQUEST)

        return ResponseEntity.badRequest().body(response)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleHttpMessageNotReadableException(e: HttpMessageNotReadableException): ResponseEntity<AppResponse<Unit>> {
        log.warn("HttpMessageNotReadableException: {}", e.message)
        val response = AppResponse.error(AppErrorType.BAD_REQUEST)

        return ResponseEntity.badRequest().body(response)
    }

    @ExceptionHandler(HandlerMethodValidationException::class)
    fun handleHandlerMethodValidationException(
        e: HandlerMethodValidationException,
    ): ResponseEntity<AppResponse<Unit>> {
        log.warn("HandlerMethodValidationException: {}", e.message)
        val response = AppResponse.error(AppErrorType.BAD_REQUEST)

        return ResponseEntity.badRequest().body(response)
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgumentException(e: IllegalArgumentException): ResponseEntity<AppResponse<Unit>> {
        log.warn("IllegalArgumentException: {}", e.message)
        val response = AppResponse.error(AppErrorType.BAD_REQUEST)

        return ResponseEntity.badRequest().body(response)
    }

    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNoResourceFoundException(e: NoResourceFoundException): ResponseEntity<AppResponse<Unit>> {
        log.warn("NoResourceFoundException: {}", e.message)

        val errorType = AppErrorType.NOT_FOUND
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
