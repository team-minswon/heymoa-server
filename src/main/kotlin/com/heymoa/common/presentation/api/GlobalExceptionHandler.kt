package com.heymoa.common.presentation.api

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.analysis.application.exception.AnalysisInProgressException
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.application.exception.MeetingNotPausedException
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.InviteeNotFoundException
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
        // 스택은 **원인이 있을 때만** 남깁니다.
        //
        // cause가 붙어 있다는 것은 아래에서 무언가 실패해 감싸 올라왔다는 뜻입니다 —
        // OAuthExchangeException이 RestClientException을 안고 오는 경우가 그렇고, 그때는
        // 스택이 HTTP 상태와 호출 위치를 알려주는 유일한 단서입니다.
        //
        // 반대로 cause 없는 도메인 예외(NoteNotFoundException 등)는 메시지가 전부입니다.
        // 정상 흐름인 403·404·409까지 요청마다 전체 스택을 남겨 로그가 부풀었습니다.
        if (e.cause != null) {
            log.warn("BaseException: {}", e.message, e)
        } else {
            log.warn("BaseException: {}", e.message)
        }

        val errorType = when (e) {
            is UserNotFoundException -> AppErrorType.USER_NOT_FOUND
            is WorkspaceNotFoundException -> AppErrorType.WORKSPACE_NOT_FOUND
            is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED
            is InviteeNotFoundException -> AppErrorType.INVITEE_NOT_FOUND
            is AlreadyWorkspaceMemberException -> AppErrorType.ALREADY_WORKSPACE_MEMBER
            is DuplicatePendingInvitationException -> AppErrorType.DUPLICATE_PENDING_INVITATION
            is InvitationNotFoundException -> AppErrorType.INVITATION_NOT_FOUND
            is InvitationNotPendingException -> AppErrorType.INVITATION_NOT_PENDING
            is InvitationAccessDeniedException -> AppErrorType.INVITATION_ACCESS_DENIED
            is ProjectNotFoundException -> AppErrorType.PROJECT_NOT_FOUND
            is ProjectHasNotesException -> AppErrorType.PROJECT_HAS_NOTES
            is NoteNotFoundException -> AppErrorType.NOTE_NOT_FOUND
            is NotMeetingStarterException -> AppErrorType.NOT_MEETING_STARTER
            is MeetingNotInProgressException -> AppErrorType.MEETING_NOT_IN_PROGRESS
            is MeetingNotPausedException -> AppErrorType.MEETING_NOT_PAUSED
            is TranscriptionSessionNotFoundException -> AppErrorType.TRANSCRIPTION_SESSION_NOT_FOUND
            is ActiveTranscriptionSessionException -> AppErrorType.ACTIVE_TRANSCRIPTION_SESSION
            is MeetingAlreadyEndedException -> AppErrorType.MEETING_ALREADY_ENDED
            is MeetingNotEndedException -> AppErrorType.MEETING_NOT_ENDED
            is AnalysisInProgressException -> AppErrorType.ANALYSIS_IN_PROGRESS
            is AnalysisJobNotFoundException -> AppErrorType.ANALYSIS_JOB_NOT_FOUND
            is IntegrationNotFoundException -> AppErrorType.INTEGRATION_NOT_FOUND
            is OAuthRefreshRequiredException -> AppErrorType.OAUTH_REAUTH_REQUIRED
            is AgentChatNotFoundException -> AppErrorType.AGENT_CHAT_NOT_FOUND
            is NotificationNotFoundException -> AppErrorType.NOTIFICATION_NOT_FOUND
            is ApprovalNotFoundException -> AppErrorType.APPROVAL_NOT_FOUND
            is NotApprovalOwnerException -> AppErrorType.NOT_APPROVAL_OWNER
            is MeetingNotActiveException -> AppErrorType.MEETING_NOT_ACTIVE
            is ChatLockedException -> AppErrorType.CHAT_LOCKED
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
