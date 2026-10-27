package com.heymoa.common.presentation.api

import com.heymoa.agentchat.application.exception.AgentApprovalInvalidException
import com.heymoa.agentchat.application.exception.AgentChatBusyException
import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatStreamGoneException
import com.heymoa.agentchat.application.exception.AgentChatSubscriptionRejectedException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.application.exception.AgentChatTurnNotFoundException
import com.heymoa.agentchat.application.exception.AgentScopeDeniedException
import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.application.exception.ScopeOutOfWorkspaceException
import com.heymoa.agentcontext.application.exception.AgentQueryInvalidException
import com.heymoa.agentcontext.application.exception.AgentQueryItemNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentAccessDisabledException
import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentOAuthRequestNotFoundException
import com.heymoa.agentdelegation.application.exception.AgentOAuthWriteScopeNotRequestedException
import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.application.exception.MeetingAnalysisRequestNotFoundException
import com.heymoa.analysis.application.exception.MeetingNotEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.application.exception.MeetingRecordingException
import com.heymoa.analysis.application.exception.MeetingReviewConfirmedException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.analysis.application.exception.MeetingReviewInvalidException
import com.heymoa.analysis.application.exception.MeetingReviewNotFoundException
import com.heymoa.auth.application.exception.DeletedUserException
import com.heymoa.auth.application.exception.DesktopLoginAdmissionUnavailableException
import com.heymoa.auth.application.exception.DesktopLoginRateLimitedException
import com.heymoa.auth.application.exception.InvalidRefreshTokenException
import com.heymoa.auth.application.exception.WithdrawalConfirmationMismatchException
import com.heymoa.common.presentation.api.response.AppErrorDetail
import com.heymoa.common.presentation.api.response.AppErrorType
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.diarization.application.exception.DiarizationNotMappedException
import com.heymoa.diarization.application.exception.SegmentNotDiarizedException
import com.heymoa.diarization.application.exception.SpeakerLabelNotFoundException
import com.heymoa.diarization.application.exception.TranscriptSegmentNotFoundException
import com.heymoa.eventstream.application.exception.EventStreamCapacityExceededException
import com.heymoa.eventstream.application.exception.EventStreamConnectionLimitExceededException
import com.heymoa.feedback.application.exception.FeedbackNotFoundException
import com.heymoa.feedback.application.exception.FeedbackRateLimitedException
import com.heymoa.integration.application.exception.IntegrationNotFoundException
import com.heymoa.integration.application.exception.InvalidDesktopAuthException
import com.heymoa.integration.application.exception.InvalidOAuthStateException
import com.heymoa.integration.application.exception.OAuthExchangeException
import com.heymoa.integration.application.exception.OAuthRefreshRequiredException
import com.heymoa.integration.application.exception.UnsupportedToolProviderException
import com.heymoa.note.application.exception.InvalidNoteAgendasException
import com.heymoa.note.application.exception.NotWorkspaceMemberException
import com.heymoa.note.application.exception.NoteAgendasClosedException
import com.heymoa.note.application.exception.NoteNotFoundException
import com.heymoa.note.application.exception.NoteParticipantsConflictException
import com.heymoa.note.application.exception.NoteResultMailRateLimitedException
import com.heymoa.note.application.exception.NoteShareMailFileTooLargeException
import com.heymoa.note.application.exception.NoteShareMailInvalidRecipientException
import com.heymoa.note.application.exception.NoteShareMailMessageTooLongException
import com.heymoa.note.application.exception.NoteShareMailNotFoundException
import com.heymoa.note.application.exception.NoteShareMailNotPdfException
import com.heymoa.note.application.exception.NoteShareMailRateLimitedException
import com.heymoa.note.application.exception.NoteShareMailTooManyRecipientsException
import com.heymoa.note.application.exception.ParticipantNotInNoteException
import com.heymoa.notification.application.exception.InvalidUnsubscribeTokenException
import com.heymoa.notification.application.exception.MailUnsubscribeRateLimitedException
import com.heymoa.notification.application.exception.NotificationNotFoundException
import com.heymoa.notification.application.exception.NotificationPreferenceNotChangeableException
import com.heymoa.outbox.application.exception.UnknownEventTypeException
import com.heymoa.project.application.exception.ProjectAnalysisRequestNotFoundException
import com.heymoa.project.application.exception.ProjectAnalysisRequestSupersededException
import com.heymoa.project.application.exception.ProjectHasNotesException
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeItemNotFoundException
import com.heymoa.project.application.exception.ProjectKnowledgePageInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeTraversalInvalidException
import com.heymoa.project.application.exception.ProjectKnowledgeUnavailableException
import com.heymoa.proposal.application.exception.ProposalChangeCursorInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNoteMismatchException
import com.heymoa.proposal.application.exception.TranscriptAnalysisSnapshotRangeInvalidException
import com.heymoa.shared.application.exception.AiResultInvalidException
import com.heymoa.shared.application.exception.MeetingAlreadyEndedException
import com.heymoa.shared.application.exception.ProjectNotFoundException
import com.heymoa.shared.application.exception.RecordingInProgressException
import com.heymoa.shared.application.exception.TermLimitExceededException
import com.heymoa.shared.domain.BaseException
import com.heymoa.shared.domain.RetryLater
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.MeetingAutoEndedException
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.user.application.exception.ConsentVersionOutdatedException
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.ConcurrentGuestLinkException
import com.heymoa.workspace.application.exception.DeletionPlanChangedException
import com.heymoa.workspace.application.exception.DuplicatePendingInvitationException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.application.exception.InvitationRateLimitedException
import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.SelfRemovalNotAllowedException
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNameMismatchException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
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

    /**
     * 레벨은 **누가 고쳐야 하는가**로 정한다.
     *
     * | 누가 | 레벨 |
     * |---|---|
     * | 화면. 예상된 4xx | INFO, 스택 없음 |
     * | 화면, 그러나 외부 연동 실패를 안고 왔다 (`logsStackTrace`) | WARN, 스택 없음 |
     * | 인프라. 5xx 로 매핑된 업무 예외 | WARN, 스택 없음 |
     * | 우리. 매핑 누락 500 | ERROR + 스택 |
     *
     * 줄에는 예외 이름·상태·메서드·경로만 key=value 로 싣는다. 예외 메시지는 사용자 값이나 외부
     * 응답을 물고 올 수 있어 싣지 않고, 어느 예외인지는 이름이 가른다. 외부 연동 실패는 cause 가
     * 외부 응답을 안고 올 수 있어 스택 대신 cause 의 이름만 남긴다.
     *
     * 4xx 전부를 WARN 으로 찍던 시절엔 재로그인과 봇의 경로 스캔이 WARN 의 70% 였다.
     * 정상 흐름이 WARN 을 채우면 진짜 WARN 이 안 보인다.
     *
     * 매핑은 [errorTypeOf] 의 `when` 에 둡니다. `AppErrorType` 은 HTTP 상태와 화면 문구를 든 presentation 의
     * 것이라 도메인 예외가 알면 계층이 섞인다. 대가는 새 예외를 만들고 `when` 을 안 고쳐도
     * 컴파일이 모르는 것 — 그 빈자리는 `BaseExceptionMappingTest` 가 메운다.
     */
    @ExceptionHandler(BaseException::class)
    fun handleBaseException(e: BaseException, request: HttpServletRequest): ResponseEntity<AppResponse<Unit>> {
        val errorType = errorTypeOf(e)
        val status = errorType.status.value()
        val exception = e.javaClass.simpleName
        when {
            // 매핑에서 빠진 예외는 우리 실수다. 사람이 봐야 한다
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

            // 경로만 싣는다 — 토큰은 쿼리에 있어 uri 에 안 실린다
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
        // 「잠시 뒤엔 된다」는 거절에만 싣는다. 화면과 클라이언트가 언제 다시 보낼지를 여기서 안다.
        val headers = HttpHeaders()
        (e as? RetryLater)?.let { headers.set(HttpHeaders.RETRY_AFTER, it.retryAfterSeconds.toString()) }
        return ResponseEntity(response, headers, errorType.status)
    }

    /**
     * 업무 예외를 `AppErrorType` 으로 옮깁니다. 응답 핸들러와 에이전트 쓰기 지표(`AgentApiAspect`)가 같은 분류를 씁니다.
     * 매핑에서 빠진 예외는 `INTERNAL_SERVER_ERROR` 로 떨어지고, 그 빈자리는 `BaseExceptionMappingTest` 가 메웁니다.
     */
    fun errorTypeOf(e: BaseException): AppErrorType = when (e) {
        is InvalidDesktopAuthException -> AppErrorType.BAD_REQUEST

        is DesktopLoginRateLimitedException -> AppErrorType.DESKTOP_LOGIN_RATE_LIMITED

        is DesktopLoginAdmissionUnavailableException -> AppErrorType.SERVICE_UNAVAILABLE

        is InvalidRefreshTokenException -> AppErrorType.INVALID_REFRESH_TOKEN

        is DeletedUserException -> AppErrorType.UNAUTHORIZED

        is WorkspaceNameMismatchException -> AppErrorType.WORKSPACE_NAME_MISMATCH

        is RecordingInProgressException -> AppErrorType.RECORDING_IN_PROGRESS

        is WithdrawalConfirmationMismatchException -> AppErrorType.WITHDRAWAL_CONFIRMATION_MISMATCH

        is DeletionPlanChangedException -> AppErrorType.DELETION_PLAN_CHANGED

        is UserNotFoundException -> AppErrorType.USER_NOT_FOUND

        is ConsentVersionOutdatedException -> AppErrorType.CONSENT_VERSION_OUTDATED

        is WorkspaceNotFoundException -> AppErrorType.WORKSPACE_NOT_FOUND

        is WorkspaceAccessDeniedException -> AppErrorType.WORKSPACE_ACCESS_DENIED

        is WorkspaceMemberNotFoundException -> AppErrorType.WORKSPACE_MEMBER_NOT_FOUND

        is WorkspaceGuestNotFoundException -> AppErrorType.WORKSPACE_GUEST_NOT_FOUND

        is ConcurrentGuestLinkException -> AppErrorType.CONCURRENT_GUEST_LINK

        is LastWorkspaceAdminException -> AppErrorType.LAST_WORKSPACE_ADMIN

        is AlreadyWorkspaceMemberException -> AppErrorType.ALREADY_WORKSPACE_MEMBER

        is DuplicatePendingInvitationException -> AppErrorType.DUPLICATE_PENDING_INVITATION

        is InvitationRateLimitedException -> AppErrorType.INVITATION_RATE_LIMITED

        is InvitationNotFoundException -> AppErrorType.INVITATION_NOT_FOUND

        is InvitationNotPendingException -> AppErrorType.INVITATION_NOT_PENDING

        is InvitationAccessDeniedException -> AppErrorType.INVITATION_ACCESS_DENIED

        is InvitationExpiredException -> AppErrorType.INVITATION_EXPIRED

        is InvitationEmailMismatchException -> AppErrorType.INVITATION_EMAIL_MISMATCH

        is ProjectNotFoundException -> AppErrorType.PROJECT_NOT_FOUND

        is ProjectHasNotesException -> AppErrorType.PROJECT_HAS_NOTES

        is TermLimitExceededException -> AppErrorType.TERM_LIMIT_EXCEEDED

        is AiResultInvalidException -> AppErrorType.BAD_REQUEST

        is AgentQueryInvalidException -> AppErrorType.BAD_REQUEST

        is AgentQueryItemNotFoundException -> AppErrorType.NOT_FOUND

        is ProjectKnowledgeItemNotFoundException -> AppErrorType.NOT_FOUND

        is ProjectKnowledgePageInvalidException -> AppErrorType.BAD_REQUEST

        is ProjectKnowledgeItemInvalidException -> AppErrorType.BAD_REQUEST

        is ProjectKnowledgeConflictException -> AppErrorType.PROJECT_KNOWLEDGE_CONFLICT

        is ProjectKnowledgeUnavailableException -> AppErrorType.PROJECT_KNOWLEDGE_UNAVAILABLE

        is NoteNotFoundException -> AppErrorType.NOTE_NOT_FOUND

        is NoteAgendasClosedException -> AppErrorType.MEETING_ALREADY_ENDED

        is InvalidNoteAgendasException -> AppErrorType.BAD_REQUEST

        is NotSessionOwnerException -> AppErrorType.NOT_SESSION_OWNER

        is SpeakerLabelNotFoundException -> AppErrorType.SPEAKER_LABEL_NOT_FOUND

        is ParticipantNotInNoteException -> AppErrorType.PARTICIPANT_NOT_IN_NOTE

        is DiarizationNotMappedException -> AppErrorType.DIARIZATION_NOT_MAPPED

        is TranscriptSegmentNotFoundException -> AppErrorType.TRANSCRIPT_SEGMENT_NOT_FOUND

        is SegmentNotDiarizedException -> AppErrorType.SEGMENT_NOT_DIARIZED

        is NotWorkspaceMemberException -> AppErrorType.NOT_WORKSPACE_MEMBER

        is NoteResultMailRateLimitedException -> AppErrorType.NOTE_RESULT_MAIL_RATE_LIMITED

        is NoteParticipantsConflictException -> AppErrorType.NOTE_PARTICIPANTS_CONFLICT

        is NoteShareMailNotPdfException -> AppErrorType.SHARE_MAIL_NOT_PDF

        is NoteShareMailFileTooLargeException -> AppErrorType.SHARE_MAIL_FILE_TOO_LARGE

        is NoteShareMailTooManyRecipientsException -> AppErrorType.SHARE_MAIL_TOO_MANY_RECIPIENTS

        is NoteShareMailInvalidRecipientException -> AppErrorType.SHARE_MAIL_INVALID_RECIPIENT

        is NoteShareMailMessageTooLongException -> AppErrorType.SHARE_MAIL_MESSAGE_TOO_LONG

        is FeedbackRateLimitedException -> AppErrorType.FEEDBACK_RATE_LIMITED

        is FeedbackNotFoundException -> AppErrorType.FEEDBACK_NOT_FOUND

        is NoteShareMailRateLimitedException -> AppErrorType.SHARE_MAIL_RATE_LIMITED

        is NoteShareMailNotFoundException -> AppErrorType.SHARE_MAIL_NOT_FOUND

        is TranscriptionSessionNotFoundException -> AppErrorType.TRANSCRIPTION_SESSION_NOT_FOUND

        is ActiveTranscriptionSessionException -> AppErrorType.ACTIVE_TRANSCRIPTION_SESSION

        is RecorderDisconnectedException -> AppErrorType.RECORDER_DISCONNECTED

        is MeetingAlreadyEndedException -> AppErrorType.MEETING_ALREADY_ENDED

        is MeetingAutoEndedException -> AppErrorType.MEETING_AUTO_ENDED

        is MeetingNotStartedException -> AppErrorType.MEETING_NOT_STARTED

        is MeetingRecordingException -> AppErrorType.MEETING_RECORDING

        is MeetingReviewConflictException -> AppErrorType.MEETING_REVIEW_CONFLICT

        is MeetingReviewConfirmedException -> AppErrorType.MEETING_REVIEW_CONFIRMED

        is MeetingReviewNotFoundException -> AppErrorType.MEETING_REVIEW_NOT_FOUND

        is MeetingReviewInvalidException -> AppErrorType.BAD_REQUEST

        is MeetingNotEndedException -> AppErrorType.MEETING_NOT_ENDED

        is AnalysisJobNotFoundException -> AppErrorType.ANALYSIS_JOB_NOT_FOUND

        is MeetingAnalysisRequestNotFoundException -> AppErrorType.MEETING_ANALYSIS_REQUEST_NOT_FOUND

        is ProjectAnalysisRequestNotFoundException -> AppErrorType.PROJECT_ANALYSIS_REQUEST_NOT_FOUND

        // 응답은 요청 없음과 같다. ai 가 이 코드로 메시지를 지운다. 예외만 달라 로그에서 갈린다(APP-832)
        is ProjectAnalysisRequestSupersededException -> AppErrorType.PROJECT_ANALYSIS_REQUEST_NOT_FOUND

        is MeetingAnalysisRequestConflictException -> AppErrorType.MEETING_ANALYSIS_CONFLICT

        is IntegrationNotFoundException -> AppErrorType.INTEGRATION_NOT_FOUND

        is AgentDelegationNotFoundException -> AppErrorType.AGENT_DELEGATION_NOT_FOUND

        is AgentOAuthRequestNotFoundException -> AppErrorType.AGENT_OAUTH_REQUEST_NOT_FOUND

        is AgentOAuthWriteScopeNotRequestedException -> AppErrorType.BAD_REQUEST

        is AgentAccessDisabledException -> AppErrorType.AGENT_ACCESS_DISABLED

        is OAuthRefreshRequiredException -> AppErrorType.OAUTH_REAUTH_REQUIRED

        is AgentChatNotFoundException -> AppErrorType.AGENT_CHAT_NOT_FOUND

        is ScopeOutOfWorkspaceException -> AppErrorType.SCOPE_OUT_OF_WORKSPACE

        is AgentChatTurnInProgressException -> AppErrorType.AGENT_CHAT_TURN_IN_PROGRESS

        is AgentChatTurnNotFoundException -> AppErrorType.AGENT_CHAT_TURN_NOT_FOUND

        is AgentApprovalInvalidException -> AppErrorType.AGENT_APPROVAL_INVALID

        is AgentScopeDeniedException -> AppErrorType.AGENT_SCOPE_DENIED

        is AgentChatSubscriptionRejectedException -> AppErrorType.AGENT_CHAT_CAPACITY_EXCEEDED

        is EventStreamCapacityExceededException -> AppErrorType.EVENT_STREAM_CAPACITY_EXCEEDED

        is EventStreamConnectionLimitExceededException -> AppErrorType.EVENT_STREAM_CONNECTION_LIMIT_EXCEEDED

        is AgentChatBusyException -> AppErrorType.AGENT_CHAT_AI_BUSY

        is AgentChatStreamGoneException -> AppErrorType.AGENT_CHAT_STREAM_GONE

        is NotificationNotFoundException -> AppErrorType.NOTIFICATION_NOT_FOUND

        is InvalidUnsubscribeTokenException -> AppErrorType.UNSUBSCRIBE_LINK_INVALID

        is MailUnsubscribeRateLimitedException -> AppErrorType.UNSUBSCRIBE_RATE_LIMITED

        // 화면은 필수·미제공 채널의 스위치를 보이지 않는다. 오면 요청이 틀린 것이라 따로 처리할 코드가 없다
        is NotificationPreferenceNotChangeableException -> AppErrorType.BAD_REQUEST

        is ApprovalNotFoundException -> AppErrorType.APPROVAL_NOT_FOUND

        is NotApprovalOwnerException -> AppErrorType.NOT_APPROVAL_OWNER

        is TranscriptAnalysisSnapshotRangeInvalidException -> AppErrorType.CONTEXT_SNAPSHOT_RANGE_INVALID

        is TranscriptAnalysisApplyInvalidException -> AppErrorType.CONTEXT_APPLY_INVALID

        is TranscriptAnalysisRunNoteMismatchException -> AppErrorType.CONTEXT_RUN_KEY_NOTE_MISMATCH

        is TranscriptAnalysisRunNotFoundException -> AppErrorType.CONTEXT_RUN_NOT_FOUND

        is ProjectKnowledgeTraversalInvalidException -> AppErrorType.BAD_REQUEST

        is ProposalChangeCursorInvalidException -> AppErrorType.BAD_REQUEST

        is InvalidOAuthStateException -> AppErrorType.BAD_REQUEST

        is UnsupportedToolProviderException -> AppErrorType.BAD_REQUEST

        is SelfRemovalNotAllowedException -> AppErrorType.BAD_REQUEST

        is OAuthExchangeException -> AppErrorType.BAD_REQUEST

        // 아래 셋은 STOMP·SQS 경로에서 나고 REST 로는 안 온다. 그래도 적는다 —
        // 빠진 이름은 BaseExceptionMappingTest 가 잡고, 오면 400 이 맞다.
        is TranscriptionSessionNotActiveException -> AppErrorType.BAD_REQUEST

        is SessionHeldByAnotherDeviceException -> AppErrorType.BAD_REQUEST

        is UnknownEventTypeException -> AppErrorType.BAD_REQUEST

        // 여기 오면 새 예외를 만들고 when 을 안 고친 것이다. 조용히 400 으로 보내던 시절엔
        // 아무도 몰랐습니다. 500 으로 보내고, handleBaseException 이 5xx 라서 ERROR 로 남깁니다.
        else -> AppErrorType.INTERNAL_SERVER_ERROR
    }

    /**
     * Spring 이 던지는 예외는 `ErrorResponse` 로 자기 상태를 안다. 그것을 그대로 쓴다 — 405·413·415
     * 처럼 우리가 개별 핸들러를 안 둔 타입이 캐치올 500 ERROR 로 떨어지던 구멍을 막는다.
     * 인터페이스는 `@ExceptionHandler` 에 못 적어서 구현 클래스를 나열한다. `ErrorResponseException`
     * 이 `ResponseStatusException` 과 `HandlerMethodValidationException` 을 덮는다.
     */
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
        // 코드는 범용으로 접어도 상태는 Spring 이 정한 것을 그대로 낸다 — 406·422·429 를 400 으로
        // 바꾸면 클라이언트가 협상 실패와 잘못된 요청을 못 가른다.
        val response = if (details.isEmpty()) AppResponse.error(errorType) else AppResponse.error(errorType, details)
        return ResponseEntity(response, status)
    }

    /**
     * 검증 실패가 들고 온 **필드별 오류**를 봉투에 옮긴다. 만드는 값이 없고, 이미 있는 것을 버리지
     * 않는 것뿐이다 — 이 자리가 비어 있어서 화면이 어느 칸을 짚어야 할지 몰랐다 (APP-669).
     *
     * **싣는 것은 위반 메시지이지 예외 메시지가 아니다.** 프레임워크 예외의 메시지는 거부된 값을
     * 물고 오는데(`rejected value [...]`) 응답은 로그보다 넓게 퍼진다. 위반 메시지는 제약이 선언한
     * 문장이라 값이 안 섞인다 — 그 사실을 `ValidationErrorDetailsTest` 가 지킨다.
     *
     * **정렬한다.** 이 값이 문서화 검사를 통해 계약 파일의 예시로 들어가므로, 순서가 실행마다
     * 달라지면 `clean openapi3` 결과가 흔들린다.
     *
     * 교차 필드 검증(`@AssertTrue`)은 그 검사 메서드의 이름이 경로로 온다 — 요청 본문에 그런 칸은
     * 없다. 그래도 싣는다. 화면이 짚을 칸을 못 찾으면 메시지만 보여주면 되고, 그게 아무것도 없는
     * 것보다 낫다.
     */
    private fun fieldErrorsOf(e: Exception): List<AppErrorDetail> = when (e) {
        is MethodArgumentNotValidException ->
            e.bindingResult.fieldErrors.mapNotNull { detailOf(it) }

        is HandlerMethodValidationException ->
            e.parameterValidationResults.flatMap { result ->
                // **본문은 파라미터 이름이 아니라 그 안의 필드 이름으로 나가야 한다.** 경로 변수에
                // 제약이 붙은 메서드에서는 `@Valid` 본문도 이쪽으로 올라오는데, 그때 위반은
                // `ParameterErrors` 안에 실제 경로(`fromSequence`)로 들어 있다. 파라미터 이름으로
                // 덮으면 화면이 `request` 라는 없는 칸을 짚는다.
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

    /**
     * 본문을 못 읽었거나(`HttpMessageNotReadableException`), 경로·쿼리 값이 타입에 안 맞거나
     * (`TypeMismatchException`), 도메인 `require` 가 사용자 입력을 거른 것(`IllegalArgumentException`).
     * 망가진 multipart 본문(`MultipartException`)도 여기다 — `MaxUploadSizeExceededException` 과 달리
     * `ErrorResponse` 가 아니라서 캐치올 500 ERROR 로 떨어지고 있었다. 보낸 쪽 잘못이라 400 이 맞다.
     *
     * **`IllegalArgumentException` 은 여기 없다.** 그것은 `require` 가 던지는 것이고 `require` 는
     * 프로그래밍 오류 전용이다(rule `exception-handling`). 400 으로 받던 시절엔 우리 코드의 계약
     * 위반이 「잘못된 요청입니다」로 위장했다. 사용자 입력은 DTO 가 막고, 여기까지 오면 500 이다
     * (APP-665).
     */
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

    /**
     * 다른 요청이 먼저 썼다 — 409 이고 WARN 이다. 재시도로 풀리는 이상이라 스택은 안 붙인다. `TransientDataAccessException` 계층 아래라
     * 이 핸들러가 더 구체적이어야 503 에 안 먹힌다.
     *
     * `DataIntegrityViolationException` 은 **여기서 받지 않는다.** 유일 제약의 경합은 발생 지점이
     * 업무 예외로 바꾼다(초대 중복, 세션 시작 등). 여기까지 온 제약 위반은 NOT NULL·외래 키처럼
     * 우리 코드나 데이터의 결함이라 캐치올 500 + ERROR 가 맞다. 409 로 접으면 버그가 숨는다.
     */
    @ExceptionHandler(OptimisticLockingFailureException::class)
    fun handleConflict(
        e: OptimisticLockingFailureException,
        request: HttpServletRequest,
    ): ResponseEntity<AppResponse<Unit>> {
        val errorType = AppErrorType.CONFLICT
        logRejected(e, errorType.status, request, warn = true)
        return ResponseEntity(AppResponse.error(errorType), errorType.status)
    }

    /**
     * Spring 이 「다시 하면 될 수 있다」로 정의한 계층 — 락 대기 실패, 쿼리 타임아웃, 일시적 연결
     * 문제. 500 은 「우리 버그」라는 뜻이라 틀리다. 503 으로 보내고 WARN 이다. 스택은 안 붙인다.
     */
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
     * 스프링 헬퍼를 **한 겹 좁혀서** 쓴다.
     *
     * 헬퍼는 사슬 어디에든 `EOFException` 이라는 **이름**이 있으면 끊김으로 친다. 제외 목록은
     * `RestClientException`·`WebClientException`·`DataAccessException`·`MessagingException` 넷뿐이라,
     * 그 밖의 것이 `EOFException` 을 안고 오면(예: SDK 예외가 감싼 스트림 실패) 서버 쪽 실패가
     * 「클라이언트가 끊었다」로 접힌다. 그러면 **본문 없는 200 이 나가고 ERROR 는 한 줄도 안 남는다** —
     * 이 이슈가 없애려는 것이 시끄러운 소음이지 조용한 삼킴이 아니다.
     *
     * 그래서 헬퍼가 참이라고 한 뒤에 한 번 더 본다 — 컨테이너·스프링이 **끊김에만** 쓰는 타입이거나,
     * 맨 아래 원인이 끊김 문구를 달고 있을 때만 받는다. 문구 둘은 헬퍼가 쓰는 것과 같다.
     */
    private fun isClientDisconnect(e: Throwable): Boolean {
        if (!DisconnectedClientHelper.isClientDisconnectedException(e)) return false
        if (e is ClientAbortException || e is AsyncRequestNotUsableException) return true
        val cause = NestedExceptionUtils.getMostSpecificCause(e).message?.lowercase() ?: return false
        return DISCONNECT_PHRASES.any { it in cause }
    }

    /**
     * **타입 변환 실패는 제약 위반이 아니다.** `@ModelAttribute` 의 숫자 칸에 글자를 보내면 바인딩이
     * 먼저 깨지는데, 그 자리는 `ValidationMessages` 를 안 타고 스프링의 기본 문장이 그대로 온다 —
     * 영어인 데다 `java.lang.String`·`long` 같은 내부 타입명을 응답에 싣는다. 우리 문장으로 갈음한다.
     *
     * 메시지가 아예 없으면 항목을 떨군다. 빈 문자열을 계약에 흘리지 않는다.
     */
    private fun detailOf(error: FieldError): AppErrorDetail? = when {
        error.codes?.any { it.startsWith(TYPE_MISMATCH_CODE) } == true ->
            AppErrorDetail(error.field, typeMismatchMessage())

        else -> error.defaultMessage?.let { AppErrorDetail(error.field, it) }
    }

    /** 검증 번들의 `Pattern` 문장과 같다. 바인딩 실패는 번들을 안 타서 여기서 언어를 고른다(PRO-65). */
    private fun typeMismatchMessage(): String =
        if (LocaleContextHolder.getLocale().language == Locale.ENGLISH.language) {
            "The format isn't valid."
        } else {
            "형식이 올바르지 않습니다."
        }

    /**
     * 거절 한 줄. 4xx 는 INFO, 5xx 는 WARN(낙관적 락 409 는 [warn] 으로 WARN)이고 스택은 안 붙인다 — 예상된 이상이다.
     *
     * **`e.message` 를 안 싣는다.** 프레임워크 예외의 메시지는 거부된 값을 그대로 물고 온다 —
     * `MethodArgumentTypeMismatchException` 은 변환에 실패한 경로·쿼리 값을, `MethodArgumentNotValid`
     * 는 `rejected value [...]` 를, `HttpMessageNotReadable` 은 본문 조각을 담는다. 경로 파라미터
     * 자리에 토큰이 잘못 실려 와도 그대로 Loki 에 남는다(rule `logging`).
     */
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
        if (e is AsyncRequestNotUsableException) {
            val cause = e.cause
            if (cause != null && DisconnectedClientHelper.isClientDisconnectedException(cause)) {
                logDisconnected(cause, request)
            } else {
                // 원인을 모르는 WARN 이다. 스택 대신 원인 이름을 남긴다.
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

    /**
     * 끊김 원인 문구를 코드로 접어 싣는다 — 원인 예외의 메시지를 그대로 싣지 않는다. 문구가
     * 없으면 `unknown` 이다.
     */
    private fun logDisconnected(e: Throwable, request: HttpServletRequest) {
        val cause = NestedExceptionUtils.getMostSpecificCause(e).message?.lowercase().orEmpty()
        val reason = DISCONNECT_PHRASES.firstOrNull { it in cause }?.replace(' ', '_') ?: "unknown"
        log.info("클라이언트 연결 끊김 무시: reason={}, method={}, uri={}", reason, request.method, request.requestURI)
    }

    private companion object {
        /** `DisconnectedClientHelper.EXCEPTION_PHRASES` 와 같다. 그쪽이 private 이라 가져다 쓸 수 없다. */
        val DISCONNECT_PHRASES = listOf("broken pipe", "connection reset by peer")

        /** 스프링이 바인딩 실패에 붙이는 코드. `typeMismatch.<객체>.<필드>` 처럼 접두어로 온다. */
        const val TYPE_MISMATCH_CODE = "typeMismatch"
    }
}
