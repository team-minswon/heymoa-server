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
import com.heymoa.billing.application.exception.BillingCardRateLimitedException
import com.heymoa.billing.application.exception.BillingInProgressException
import com.heymoa.billing.application.exception.BillingMethodInUseException
import com.heymoa.billing.application.exception.BillingNotAvailableException
import com.heymoa.billing.application.exception.BillingPaymentMethodNotFoundException
import com.heymoa.billing.application.exception.BillingPaymentNotFoundException
import com.heymoa.billing.application.exception.BillingRequestKeyConflictException
import com.heymoa.billing.application.exception.BillingSetupNotFoundException
import com.heymoa.billing.application.exception.BillingStateChangedException
import com.heymoa.billing.application.exception.RecordingQuotaExceededException
import com.heymoa.common.presentation.api.response.AppErrorType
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
import com.heymoa.note.application.exception.DemoMeetingDateConflictException
import com.heymoa.note.application.exception.DemoMeetingDateInvalidException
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
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.application.exception.MeetingAutoEndedException
import com.heymoa.transcription.application.exception.NotSessionOwnerException
import com.heymoa.transcription.application.exception.RecorderDisconnectedException
import com.heymoa.transcription.application.exception.SessionHeldByAnotherDeviceException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.application.exception.TranscriptionSessionNotFoundException
import com.heymoa.user.application.exception.ConsentVersionOutdatedException
import com.heymoa.user.application.exception.NotOperatorException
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

/**
 * 업무 예외를 `AppErrorType` 으로 옮기는 매핑 표입니다. 핸들러의 로그·응답 정책과 따로 읽고 고칠 수 있게 파일을 갈랐습니다(APP-1540).
 * 응답 핸들러와 에이전트 쓰기 지표(`AgentApiAspect`)가 같은 분류를 씁니다.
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

    // 운영자가 아니면 없는 경로와 같은 404 다(APP-1615). 입구를 드러내지 않는다
    is NotOperatorException -> AppErrorType.NOT_FOUND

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

    is DemoMeetingDateInvalidException -> AppErrorType.BAD_REQUEST

    is DemoMeetingDateConflictException -> AppErrorType.DEMO_MEETING_DATE_CONFLICT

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

    is MeetingAnalysisRequestConflictException -> AppErrorType.MEETING_ANALYSIS_CONFLICT

    is IntegrationNotFoundException -> AppErrorType.INTEGRATION_NOT_FOUND

    is AgentDelegationNotFoundException -> AppErrorType.AGENT_DELEGATION_NOT_FOUND

    is AgentOAuthRequestNotFoundException -> AppErrorType.AGENT_OAUTH_REQUEST_NOT_FOUND

    is AgentOAuthWriteScopeNotRequestedException -> AppErrorType.BAD_REQUEST

    is AgentAccessDisabledException -> AppErrorType.AGENT_ACCESS_DISABLED

    is BillingRequestKeyConflictException -> AppErrorType.REQUEST_KEY_CONFLICT

    is BillingStateChangedException -> AppErrorType.BILLING_STATE_CHANGED

    is BillingInProgressException -> AppErrorType.BILLING_IN_PROGRESS

    is BillingCardRateLimitedException -> AppErrorType.BILLING_CARD_RATE_LIMITED

    is BillingNotAvailableException -> AppErrorType.BILLING_NOT_AVAILABLE

    is BillingSetupNotFoundException -> AppErrorType.BILLING_SETUP_NOT_FOUND

    is BillingMethodInUseException -> AppErrorType.BILLING_METHOD_IN_USE

    is BillingPaymentNotFoundException -> AppErrorType.BILLING_PAYMENT_NOT_FOUND

    is BillingPaymentMethodNotFoundException -> AppErrorType.BILLING_PAYMENT_METHOD_NOT_FOUND

    is RecordingQuotaExceededException -> AppErrorType.RECORDING_QUOTA_EXCEEDED

    // 공개 callback 의 값이 등록과 맞지 않는다. 화면은 등록 결과 화면에서 상태를 다시 읽을 뿐이라 따로 가르지 않는다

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
