package com.heymoa.common.presentation.api

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatStreamGoneException
import com.heymoa.agentchat.application.exception.AgentChatSubscriptionRejectedException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.common.application.exception.AiResultInvalidException
import com.heymoa.common.domain.BaseException
import com.heymoa.common.presentation.api.response.AppErrorDetail
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.application.exception.ParticipantNotInNoteException
import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.note.application.exception.MeetingInProgressException
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteAgendaFrozenException
import com.heymoa.note.application.exception.NoteAgendaNotFoundException
import com.heymoa.note.application.exception.NoteApprovedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.proposal.application.exception.ProposalChangeCursorInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.application.exception.TranscriptAnalysisSnapshotRangeInvalidException
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.DuplicateTranscriptionConnectionException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.ConcurrentGuestLinkException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import jakarta.servlet.http.HttpServletRequest
import org.slf4j.LoggerFactory
import org.springframework.core.NestedExceptionUtils
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.http.converter.HttpMessageNotWritableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.async.AsyncRequestNotUsableException
import org.springframework.web.method.annotation.HandlerMethodValidationException
import org.springframework.web.servlet.resource.NoResourceFoundException
import org.springframework.web.util.DisconnectedClientHelper

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException): ResponseEntity<AppResponse<Unit>> {
        // 스택은 예외가 필요하다고 선언할 때만 남깁니다(BaseException.logsStackTrace).
        // cause 유무로 가르면 정상 409인 동시 초대 충돌(DB 제약 위반을 cause로 안음)까지
        // 스택을 남기고, 외부 연동 장애는 반대로 놓칩니다. 판단은 예외가 스스로 합니다.
        // 예외 이름을 함께 남깁니다. 메시지 없이 던지는 예외가 있어서(`BaseException: null`),
        // 스택을 걷어낸 뒤에는 이름이 없으면 어느 예외인지조차 알 수 없습니다.
        if (e.logsStackTrace) {
            log.warn("BaseException[{}]: {}", e.javaClass.simpleName, e.message, e)
        } else {
            log.warn("BaseException[{}]: {}", e.javaClass.simpleName, e.message)
        }

        val errorType = when (e) {
            is InvalidRefreshTokenException -> AppErrorType.INVALID_REFRESH_TOKEN

            is UserNotFoundException -> AppErrorType.USER_NOT_FOUND

            is WorkspaceNotFoundException -> AppErrorType.WORKSPACE_NOT_FOUND

            is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED

            is WorkspaceMemberNotFoundException -> AppErrorType.WORKSPACE_MEMBER_NOT_FOUND

            is WorkspaceGuestNotFoundException -> AppErrorType.WORKSPACE_GUEST_NOT_FOUND

            is ConcurrentGuestLinkException -> AppErrorType.CONCURRENT_GUEST_LINK

            is LastWorkspaceAdminException -> AppErrorType.LAST_WORKSPACE_ADMIN

            is AlreadyWorkspaceMemberException -> AppErrorType.ALREADY_WORKSPACE_MEMBER

            is DuplicatePendingInvitationException -> AppErrorType.DUPLICATE_PENDING_INVITATION

            is InvitationNotFoundException -> AppErrorType.INVITATION_NOT_FOUND

            is InvitationNotPendingException -> AppErrorType.INVITATION_NOT_PENDING

            is InvitationAccessDeniedException -> AppErrorType.INVITATION_ACCESS_DENIED

            is InvitationExpiredException -> AppErrorType.INVITATION_EXPIRED

            is InvitationEmailMismatchException -> AppErrorType.INVITATION_EMAIL_MISMATCH

            is ProjectNotFoundException -> AppErrorType.PROJECT_NOT_FOUND

            is ProjectHasNotesException -> AppErrorType.PROJECT_HAS_NOTES

            is AiResultInvalidException -> AppErrorType.BAD_REQUEST

            is ProjectKnowledgeItemNotFoundException -> AppErrorType.NOT_FOUND

            is ProjectKnowledgePageInvalidException -> AppErrorType.BAD_REQUEST

            is ProjectKnowledgeItemInvalidException -> AppErrorType.BAD_REQUEST

            is ProjectKnowledgeConflictException -> AppErrorType.PROJECT_KNOWLEDGE_CONFLICT

            is ProjectKnowledgeUnavailableException -> AppErrorType.PROJECT_KNOWLEDGE_UNAVAILABLE

            is NoteNotFoundException -> AppErrorType.NOTE_NOT_FOUND

            is NoteAgendaNotFoundException -> AppErrorType.NOT_FOUND

            is NoteAgendaFrozenException -> AppErrorType.MEETING_ALREADY_ENDED

            is NotMeetingStarterException -> AppErrorType.NOT_MEETING_STARTER

            is SpeakerLabelNotFoundException -> AppErrorType.SPEAKER_LABEL_NOT_FOUND

            is ParticipantNotInNoteException -> AppErrorType.PARTICIPANT_NOT_IN_NOTE

            is DiarizationNotMappedException -> AppErrorType.DIARIZATION_NOT_MAPPED

            is TranscriptSegmentNotFoundException -> AppErrorType.TRANSCRIPT_SEGMENT_NOT_FOUND

            is SegmentNotDiarizedException -> AppErrorType.SEGMENT_NOT_DIARIZED

            is MeetingInProgressException -> AppErrorType.MEETING_IN_PROGRESS

            is NoteApprovedException -> AppErrorType.NOTE_APPROVED

            is NotWorkspaceMemberException -> AppErrorType.NOT_WORKSPACE_MEMBER

            is TranscriptionSessionNotFoundException -> AppErrorType.TRANSCRIPTION_SESSION_NOT_FOUND

            is ActiveTranscriptionSessionException -> AppErrorType.ACTIVE_TRANSCRIPTION_SESSION

            is MeetingAlreadyEndedException -> AppErrorType.MEETING_ALREADY_ENDED

            is MeetingNotStartedException -> AppErrorType.MEETING_NOT_STARTED

            is MeetingReviewConflictException -> AppErrorType.MEETING_REVIEW_CONFLICT

            is MeetingReviewNotFoundException -> AppErrorType.MEETING_REVIEW_NOT_FOUND

            is MeetingReviewInvalidException -> AppErrorType.BAD_REQUEST

            is MeetingNotEndedException -> AppErrorType.MEETING_NOT_ENDED

            is AnalysisJobNotFoundException -> AppErrorType.ANALYSIS_JOB_NOT_FOUND

            is MeetingAnalysisRequestNotFoundException -> AppErrorType.MEETING_ANALYSIS_REQUEST_NOT_FOUND

            is MeetingAnalysisRequestConflictException -> AppErrorType.MEETING_ANALYSIS_CONFLICT

            is IntegrationNotFoundException -> AppErrorType.INTEGRATION_NOT_FOUND

            is OAuthRefreshRequiredException -> AppErrorType.OAUTH_REAUTH_REQUIRED

            is AgentChatNotFoundException -> AppErrorType.AGENT_CHAT_NOT_FOUND

            is ScopeOutOfWorkspaceException -> AppErrorType.SCOPE_OUT_OF_WORKSPACE

            is AgentChatTurnInProgressException -> AppErrorType.AGENT_CHAT_TURN_IN_PROGRESS

            is AgentChatTurnNotFoundException -> AppErrorType.AGENT_CHAT_TURN_NOT_FOUND

            is AgentChatSubscriptionRejectedException -> AppErrorType.AGENT_CHAT_CAPACITY_EXCEEDED

            is AgentChatStreamGoneException -> AppErrorType.AGENT_CHAT_STREAM_GONE

            is NotificationNotFoundException -> AppErrorType.NOTIFICATION_NOT_FOUND

            is ApprovalNotFoundException -> AppErrorType.APPROVAL_NOT_FOUND

            is NotApprovalOwnerException -> AppErrorType.NOT_APPROVAL_OWNER

            is TranscriptAnalysisSnapshotRangeInvalidException -> AppErrorType.CONTEXT_SNAPSHOT_RANGE_INVALID

            is TranscriptAnalysisApplyInvalidException -> AppErrorType.CONTEXT_APPLY_INVALID

            is TranscriptAnalysisRunNoteMismatchException -> AppErrorType.CONTEXT_RUN_KEY_NOTE_MISMATCH

            is TranscriptAnalysisRunNotFoundException -> AppErrorType.CONTEXT_RUN_NOT_FOUND

            is ProjectKnowledgeTraversalInvalidException -> AppErrorType.BAD_REQUEST

            is ProposalChangeCursorInvalidException -> AppErrorType.BAD_REQUEST

            is InvalidOAuthStateException -> AppErrorType.BAD_REQUEST

            is OAuthExchangeException -> AppErrorType.BAD_REQUEST

            // 아래 셋은 STOMP·SQS 경로에서 나고 REST 로는 안 온다. 그래도 적는다 —
            // 빠진 이름은 BaseExceptionMappingTest 가 잡고, 오면 400 이 맞다.
            is TranscriptionSessionNotActiveException -> AppErrorType.BAD_REQUEST

            is DuplicateTranscriptionConnectionException -> AppErrorType.BAD_REQUEST

            is UnknownEventTypeException -> AppErrorType.BAD_REQUEST

            else -> {
                // 여기 오면 새 예외를 만들고 when 을 안 고친 것이다. 조용히 400 으로 보내던
                // 시절엔 아무도 몰랐다. 시끄럽게 500 으로 보내고 ERROR 로 남긴다.
                log.error("매핑 없는 BaseException: {}", e.javaClass.name)
                AppErrorType.INTERNAL_SERVER_ERROR
            }
        }
        val response = when (e) {
            // **409 는 실패가 아니라 재진입 신호다.** 도는 턴의 id 를 함께 안 실으면 이것을 받은
            // 화면이 곧바로 히스토리를 한 번 더 쳐서 같은 것을 알아낸다.
            //
            // 공용 오류 봉투에 필드를 더하지 않고 `details` 를 쓴다 — 엔드포인트 하나 때문에
            // 모든 응답이 빈 필드를 하나씩 이고 다니게 할 이유가 없다.
            is AgentChatTurnInProgressException ->
                e.activeTurnId
                    ?.let { AppResponse.error(errorType, listOf(AppErrorDetail("activeTurnId", it))) }
                    ?: AppResponse.error(errorType)

            else -> AppResponse.error(errorType)
        }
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

    @ExceptionHandler(
        org.springframework.web.bind.MissingServletRequestParameterException::class,
        org.springframework.web.method.annotation.MethodArgumentTypeMismatchException::class,
    )
    fun handleRequestParameterException(e: Exception): ResponseEntity<AppResponse<Unit>> {
        log.warn("요청 경로 형식 오류: exceptionType={}", e.javaClass.simpleName)
        return ResponseEntity.badRequest().body(AppResponse.error(AppErrorType.BAD_REQUEST))
    }

    @ExceptionHandler(NoResourceFoundException::class)
    fun handleNoResourceFoundException(e: NoResourceFoundException): ResponseEntity<AppResponse<Unit>> {
        log.warn("NoResourceFoundException: {}", e.message)

        val errorType = AppErrorType.NOT_FOUND
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }

    /**
     * ★ **끊김은 맨 앞에서 한 번만 가른다.** 브라우저가 끊은 것은 서버 고장이 아닌데, 응답
     * 형식마다 다른 껍데기를 입고 온다 — SSE 는 `AsyncRequestNotUsableException`, JSON 은
     * Jackson 3 가 `IOException` 을 `JacksonIOException` 으로 감싸고 Spring 7 컨버터가 다시 감싼
     * `HttpMessageNotWritableException`, 바이트·문자열은 Tomcat 의 `ClientAbortException`.
     * 타입별 핸들러로 쪼개면 하나를 놓친다(JSON 이 실제로 ERROR 로 새어 알람을 울렸다). 판정은
     * 원인 사슬을 타는 `DisconnectedClientHelper` 에 맡긴다.
     *
     * **`null` 을 돌려준다.** 스프링이 「응답은 이미 처리됐다」로 보고 아무것도 안 쓴다 —
     * 죽은 소켓에 500 봉투를 쓰려다 또 실패해 한 줄이 더 붙는 일을 막는다.
     *
     * ### 왜 INFO 인가, 왜 DEBUG 가 아닌가
     *
     * 스프링은 끊김을 DEBUG 로 내린다. 운영은 `root: INFO` 라 DEBUG 는 한 줄도 안 나가고,
     * 끊김이 갑자기 늘어도(프록시 타임아웃, 느린 응답, 재연결 폭주) 아무도 모른다. INFO 로
     * 남기고 원인 문구를 그대로 싣는다 — `broken pipe` 냐 `connection reset` 이냐가
     * 탭 닫기와 프록시 타임아웃을 가르는 단서다.
     *
     * ### `AsyncRequestNotUsableException` 만 원인을 본다
     *
     * 헬퍼는 이 **타입 자체**를 끊김으로 친다. 하지만 던지는 자리가 셋이다 — 끊김 통지,
     * `ServletOutputStream` 쓰기 실패, 응답 오류. 원인이 끊김일 때만 그렇게 적고, 아니면
     * WARN 으로 스택째 남긴다. 모르는 것을 안다고 적으면 다음 사람이 그 문장을 믿는다.
     */
    @ExceptionHandler(Exception::class)
    fun handleException(e: Exception, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>>? {
        val where = "${request.method} ${request.requestURI}"
        if (e is AsyncRequestNotUsableException) {
            val cause = e.cause
            if (cause != null && DisconnectedClientHelper.isClientDisconnectedException(cause)) {
                log.info("클라이언트가 끊었습니다: {} - {}", where, cause.message)
            } else {
                log.warn("비동기 응답을 쓸 수 없습니다: {} - {}", where, e.message, e)
            }
            return null
        }
        if (DisconnectedClientHelper.isClientDisconnectedException(e)) {
            log.info("클라이언트가 끊었습니다: {} - {}", where, NestedExceptionUtils.getMostSpecificCause(e).message)
            return null
        }
        if (e is HttpMessageNotWritableException) {
            log.error("응답 직렬화 실패: {} - {}", where, e.message, e)
        } else {
            log.error("Exception: {} - {}", where, e.message, e)
        }

        val errorType = AppErrorType.INTERNAL_SERVER_ERROR
        val response = AppResponse.error(errorType)
        return ResponseEntity(response, errorType.status)
    }
}
