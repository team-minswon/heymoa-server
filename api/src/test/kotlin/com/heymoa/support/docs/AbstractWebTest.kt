package com.heymoa.support.docs

import com.heymoa.agentchat.application.AgentChatTurnMetrics
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.AgentChatTurnStreamAccessHandler
import com.heymoa.agentchat.application.AgentScopeHandler
import com.heymoa.agentchat.application.CancelAgentChatTurnService
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.DeleteAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.GetAgentChatsService
import com.heymoa.agentchat.application.RenameAgentChatService
import com.heymoa.agentchat.application.ResolveToolApprovalService
import com.heymoa.agentchat.application.SendAgentChatMessageService
import com.heymoa.agentchat.application.SettleAgentChatTurnHandler
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.presentation.api.AgentChatStreamPump
import com.heymoa.agentchat.presentation.api.AgentWriteRunner
import com.heymoa.agentcontext.application.ExpandAgentProposalRelationsService
import com.heymoa.agentcontext.application.GetAgentAgendaPageService
import com.heymoa.agentcontext.application.GetAgentKnowledgeCandidatesService
import com.heymoa.agentcontext.application.GetAgentKnowledgePageService
import com.heymoa.agentcontext.application.GetAgentKnowledgeRelationsService
import com.heymoa.agentcontext.application.GetAgentKnowledgeSourceService
import com.heymoa.agentcontext.application.GetAgentMeetingLinksService
import com.heymoa.agentcontext.application.GetAgentMeetingPageService
import com.heymoa.agentcontext.application.GetAgentProposalCandidatesService
import com.heymoa.agentcontext.application.GetAgentProposalPageService
import com.heymoa.agentcontext.application.GetAgentProposalSourceService
import com.heymoa.agentcontext.application.GetAgentTaskCandidatesService
import com.heymoa.agentcontext.application.GetAgentTaskPageService
import com.heymoa.agentcontext.application.GetAgentTranscriptPageService
import com.heymoa.agentcontext.application.GetInternalNoteContextService
import com.heymoa.agentcontext.application.GetInternalTranscriptSegmentsService
import com.heymoa.agentcontext.application.GetInternalTranscriptUpdatesService
import com.heymoa.agentcontext.application.GetInternalWorkspaceNotesService
import com.heymoa.agentdelegation.application.ApproveAgentOAuthConsentService
import com.heymoa.agentdelegation.application.ChangeWorkspaceAgentAccessService
import com.heymoa.agentdelegation.application.CreateAgentDelegationService
import com.heymoa.agentdelegation.application.DenyAgentOAuthConsentService
import com.heymoa.agentdelegation.application.GetAgentDelegationUsagesService
import com.heymoa.agentdelegation.application.GetAgentDelegationsService
import com.heymoa.agentdelegation.application.GetAgentOAuthConsentService
import com.heymoa.agentdelegation.application.GetWorkspaceAgentDelegationsService
import com.heymoa.agentdelegation.application.RevokeAgentDelegationService
import com.heymoa.agentdelegation.application.RevokeWorkspaceAgentDelegationService
import com.heymoa.analysis.application.AddMeetingReviewItemHandler
import com.heymoa.analysis.application.AddMeetingReviewItemService
import com.heymoa.analysis.application.AssigneeHandler
import com.heymoa.analysis.application.BatchPatchMeetingReviewItemsService
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.analysis.application.GetLatestAnalysisService
import com.heymoa.analysis.application.GetMeetingAnalysisFlowService
import com.heymoa.analysis.application.GetMeetingAnalysisRequestBodyService
import com.heymoa.analysis.application.GetMeetingReviewService
import com.heymoa.analysis.application.GetMeetingReviewSummaryService
import com.heymoa.analysis.application.GetNoteTidyStatusService
import com.heymoa.analysis.application.MeetingReviewSuggestionHandler
import com.heymoa.analysis.application.PatchMeetingReviewItemHandler
import com.heymoa.analysis.application.ReceiveMeetingAnalysisCallbackService
import com.heymoa.analysis.application.RecordMeetingAnalysisRejectionHandler
import com.heymoa.analysis.application.ReplacementTargetHandler
import com.heymoa.analysis.application.RequestMeetingAnalysisService
import com.heymoa.analysis.application.UpdateMeetingReviewItemService
import com.heymoa.analysis.infra.ai.MeetingAnalysisResponseReader
import com.heymoa.analysis.presentation.api.MeetingAnalysisCallbackReader
import com.heymoa.analysis.presentation.api.MeetingReviewResponseAssembler
import com.heymoa.auth.application.DesktopAuthHandler
import com.heymoa.auth.application.GetAuthSessionService
import com.heymoa.auth.application.LogoutService
import com.heymoa.auth.application.RealtimeTicketPort
import com.heymoa.auth.application.RefreshTokensService
import com.heymoa.auth.application.WithdrawAccountService
import com.heymoa.auth.infra.DesktopLoginAdmission
import com.heymoa.auth.presentation.api.AuthCookieWriter
import com.heymoa.billing.application.AcknowledgeBillingReviewService
import com.heymoa.billing.application.CancelBillingSetupService
import com.heymoa.billing.application.CancelBillingSubscriptionService
import com.heymoa.billing.application.CreateBillingSetupService
import com.heymoa.billing.application.DeleteBillingPaymentMethodService
import com.heymoa.billing.application.GetBillingPaymentService
import com.heymoa.billing.application.GetBillingReviewsService
import com.heymoa.billing.application.GetMyBillingPaymentsService
import com.heymoa.billing.application.GetMyBillingSetupService
import com.heymoa.billing.application.GetRecordingUsageService
import com.heymoa.billing.application.GetWorkspaceBillingPaymentsService
import com.heymoa.billing.application.GetWorkspaceBillingService
import com.heymoa.billing.application.ListAdminWorkspaceUsageService
import com.heymoa.billing.application.RequestOperatorRefundService
import com.heymoa.billing.application.ResolveChargeAttemptService
import com.heymoa.billing.application.ResolveRefundService
import com.heymoa.billing.application.ResumeBillingSubscriptionService
import com.heymoa.billing.application.SubmitBillingCardService
import com.heymoa.common.presentation.api.ApiLocaleResolver
import com.heymoa.common.presentation.api.GlobalExceptionHandler
import com.heymoa.common.presentation.api.security.AppResponseWriter
import com.heymoa.common.presentation.api.security.CookieBearerTokenResolver
import com.heymoa.common.presentation.api.security.RestAccessDeniedHandler
import com.heymoa.common.presentation.api.security.RestAuthenticationEntryPoint
import com.heymoa.common.presentation.api.security.SecurityConfig
import com.heymoa.common.presentation.api.security.oauth2.HttpCookieOAuth2AuthorizationRequestRepository
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationFailureHandler
import com.heymoa.common.presentation.api.security.oauth2.OAuth2AuthenticationSuccessHandler
import com.heymoa.diarization.application.AssignNoteSpeakerService
import com.heymoa.diarization.application.AssignNoteSpeakersService
import com.heymoa.diarization.application.AssignSegmentSpeakerService
import com.heymoa.diarization.application.UnassignSegmentSpeakerService
import com.heymoa.diarization.presentation.api.PyannoteWebhookController
import com.heymoa.eventstream.presentation.api.EventStreamRegistry
import com.heymoa.feedback.application.CreateFeedbackService
import com.heymoa.feedback.application.ListAdminFeedbacksService
import com.heymoa.feedback.application.ListMyFeedbacksService
import com.heymoa.feedback.application.MarkFeedbackAnswersSeenService
import com.heymoa.feedback.application.RegisterFeedbackAnswerService
import com.heymoa.integration.application.CompleteToolConnectionService
import com.heymoa.integration.application.DesktopConnectionPort
import com.heymoa.integration.application.DisconnectToolService
import com.heymoa.integration.application.GetToolConnectionsService
import com.heymoa.integration.application.OAuthStateHandler
import com.heymoa.integration.application.StartToolConnectionService
import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.GetNoteService
import com.heymoa.note.application.GetNoteShareMailService
import com.heymoa.note.application.GetNotesService
import com.heymoa.note.application.GetWorkspaceNotesService
import com.heymoa.note.application.NoteAgendasHandler
import com.heymoa.note.application.PatchNoteHandler
import com.heymoa.note.application.ReadNoteAgendasService
import com.heymoa.note.application.ReplaceNoteGuestParticipantsService
import com.heymoa.note.application.ReplaceNoteParticipantsService
import com.heymoa.note.application.SendNoteResultMailService
import com.heymoa.note.application.SendNoteShareMailService
import com.heymoa.note.application.SetDemoMeetingDateService
import com.heymoa.note.application.SettleNoteAgendasService
import com.heymoa.note.application.UpdateNoteContextService
import com.heymoa.note.application.UpdateNoteService
import com.heymoa.notification.application.ChangeMarketingConsentService
import com.heymoa.notification.application.ChangeNotificationMutesService
import com.heymoa.notification.application.ChangeNotificationPreferenceService
import com.heymoa.notification.application.GetMailUnsubscribeService
import com.heymoa.notification.application.GetNotificationSettingsService
import com.heymoa.notification.application.GetNotificationsService
import com.heymoa.notification.application.GetUnreadNotificationCountService
import com.heymoa.notification.application.MarkAllNotificationsReadService
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.application.ResetNotificationSettingsService
import com.heymoa.notification.application.UnsubscribeMailService
import com.heymoa.project.application.ApproveMeetingReviewService
import com.heymoa.project.application.CreateProjectDecisionService
import com.heymoa.project.application.CreateProjectService
import com.heymoa.project.application.CreateProjectTaskService
import com.heymoa.project.application.DeleteProjectService
import com.heymoa.project.application.EndProjectDecisionService
import com.heymoa.project.application.ExpandProjectKnowledgeRelationsService
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.application.GetMeetingRecordChangesService
import com.heymoa.project.application.GetNoteDeletionReconnectionService
import com.heymoa.project.application.GetProjectDecisionRevisionsService
import com.heymoa.project.application.GetProjectDecisionService
import com.heymoa.project.application.GetProjectKnowledgeChangesService
import com.heymoa.project.application.GetProjectKnowledgeService
import com.heymoa.project.application.GetProjectMeetingLinksService
import com.heymoa.project.application.GetProjectService
import com.heymoa.project.application.GetProjectTaskRevisionsService
import com.heymoa.project.application.GetProjectTasksService
import com.heymoa.project.application.GetProjectsService
import com.heymoa.project.application.GetWorkspaceTasksService
import com.heymoa.project.application.ListProjectDecisionsService
import com.heymoa.project.application.ListProjectKnowledgeService
import com.heymoa.project.application.PatchProjectTaskHandler
import com.heymoa.project.application.ReceiveNoteDeletionReconnectionService
import com.heymoa.project.application.SupersedeProjectDecisionService
import com.heymoa.project.application.UpdateProjectDecisionService
import com.heymoa.project.application.UpdateProjectService
import com.heymoa.project.application.UpdateProjectTaskService
import com.heymoa.project.infra.ai.NoteDeletionReconnectionJsonCodec
import com.heymoa.proposal.application.AppendRelationEventsService
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetProposalChangesService
import com.heymoa.proposal.application.GetProposalRevisionsService
import com.heymoa.proposal.application.GetProposalsService
import com.heymoa.proposal.application.GetRelationEventsService
import com.heymoa.proposal.application.GetTranscriptAnalysisRunService
import com.heymoa.proposal.application.GetTranscriptAnalysisSnapshotService
import com.heymoa.shared.infra.AgentBatchWriteProperties
import com.heymoa.shared.infra.AuthProperties
import com.heymoa.shared.infra.BillingProperties
import com.heymoa.shared.infra.IntegrationProperties
import com.heymoa.shared.infra.UserEventStreamProperties
import com.heymoa.transcription.application.GetNoteTranscriptService
import com.heymoa.transcription.application.GetTranscriptionSessionService
import com.heymoa.transcription.application.StartTranscriptionSessionService
import com.heymoa.user.application.ChangeUserLanguageService
import com.heymoa.user.application.GetCurrentUserInfoService
import com.heymoa.user.application.ListAdminUsersService
import com.heymoa.user.application.OperatorAccessHandler
import com.heymoa.user.application.RecordConsentService
import com.heymoa.workspace.application.AcceptWorkspaceInvitationByTokenService
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.AddWorkspaceTermService
import com.heymoa.workspace.application.AddWorkspaceTermsService
import com.heymoa.workspace.application.CancelWorkspaceInvitationService
import com.heymoa.workspace.application.ChangeWorkspaceMemberRoleService
import com.heymoa.workspace.application.CreateWorkspaceGuestService
import com.heymoa.workspace.application.CreateWorkspaceInvitationService
import com.heymoa.workspace.application.CreateWorkspaceService
import com.heymoa.workspace.application.DeclineWorkspaceInvitationService
import com.heymoa.workspace.application.DeleteWorkspaceGuestService
import com.heymoa.workspace.application.DeleteWorkspaceService
import com.heymoa.workspace.application.DeleteWorkspaceTermService
import com.heymoa.workspace.application.GetAccountDeletionPlanService
import com.heymoa.workspace.application.GetWorkspaceGuestsService
import com.heymoa.workspace.application.GetWorkspaceInvitationsService
import com.heymoa.workspace.application.GetWorkspaceMembersService
import com.heymoa.workspace.application.GetWorkspaceService
import com.heymoa.workspace.application.GetWorkspaceTermsService
import com.heymoa.workspace.application.GetWorkspacesService
import com.heymoa.workspace.application.LeaveWorkspaceService
import com.heymoa.workspace.application.LinkWorkspaceGuestService
import com.heymoa.workspace.application.PreviewWorkspaceGuestLinkService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.RenameWorkspaceGuestService
import com.heymoa.workspace.application.RenameWorkspaceMemberService
import com.heymoa.workspace.application.UpdateWorkspaceService
import com.ninjasquad.springmockk.MockkBean
import com.ninjasquad.springmockk.MockkSpyBean
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.context.annotation.ComponentScan
import org.springframework.context.annotation.FilterType
import org.springframework.context.annotation.Import
import org.springframework.core.task.TaskExecutor
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.web.context.WebApplicationContext
import tools.jackson.databind.ObjectMapper

@WebMvcTest(
    excludeFilters = [
        ComponentScan.Filter(
            type = FilterType.ASSIGNABLE_TYPE,
            classes = [PyannoteWebhookController::class],
        ),
    ],
)
@MockkBean(
    types = [
        AcceptWorkspaceInvitationByTokenService::class,
        AcceptWorkspaceInvitationService::class,
        AddMeetingReviewItemHandler::class,
        AddMeetingReviewItemService::class,
        CancelBillingSetupService::class,
        SubmitBillingCardService::class,
        CreateBillingSetupService::class,
        GetMyBillingSetupService::class,
        GetWorkspaceBillingService::class,
        CancelBillingSubscriptionService::class,
        ResumeBillingSubscriptionService::class,
        RequestOperatorRefundService::class,
        GetBillingReviewsService::class,
        ResolveChargeAttemptService::class,
        ResolveRefundService::class,
        AcknowledgeBillingReviewService::class,
        GetBillingPaymentService::class,
        GetMyBillingPaymentsService::class,
        GetWorkspaceBillingPaymentsService::class,
        DeleteBillingPaymentMethodService::class,
        DeleteWorkspaceService::class,
        GetAccountDeletionPlanService::class,
        WithdrawAccountService::class,
        AgentChatStreamReader::class,
        AgentChatTurnStreamAccessHandler::class,
        AgentScopeHandler::class,
        AgentWriteRunner::class,
        AppendRelationEventsService::class,
        ApplyTranscriptAnalysisRunService::class,
        ApproveAgentOAuthConsentService::class,
        ApproveMeetingReviewService::class,
        AssignNoteSpeakerService::class,
        AssignNoteSpeakersService::class,
        AssignSegmentSpeakerService::class,
        UnassignSegmentSpeakerService::class,
        AssigneeHandler::class,
        BatchPatchMeetingReviewItemsService::class,
        AddWorkspaceTermService::class,
        AddWorkspaceTermsService::class,
        CancelAgentChatTurnService::class,
        CancelWorkspaceInvitationService::class,
        ChangeWorkspaceAgentAccessService::class,
        ChangeWorkspaceMemberRoleService::class,
        CompleteToolConnectionService::class,
        CreateAgentChatService::class,
        DeleteAgentChatService::class,
        RenameAgentChatService::class,
        CreateAgentDelegationService::class,
        CreateNoteGuestParticipantService::class,
        CreateNoteService::class,
        CreateProjectService::class,
        CreateProjectDecisionService::class,
        EndProjectDecisionService::class,
        GetProjectDecisionRevisionsService::class,
        GetProjectDecisionService::class,
        ListProjectDecisionsService::class,
        SupersedeProjectDecisionService::class,
        UpdateProjectDecisionService::class,
        CreateProjectTaskService::class,
        CreateWorkspaceGuestService::class,
        CreateWorkspaceInvitationService::class,
        CreateWorkspaceService::class,
        DeclineWorkspaceInvitationService::class,
        DeleteNoteService::class,
        DeleteProjectService::class,
        DeleteWorkspaceGuestService::class,
        DeleteWorkspaceTermService::class,
        DenyAgentOAuthConsentService::class,
        DisconnectToolService::class,
        EndMeetingService::class,
        ExpandProjectKnowledgeRelationsService::class,
        GetAgentChatMessagesService::class,
        GetAgentChatsService::class,
        GetAgentDelegationUsagesService::class,
        GetAgentDelegationsService::class,
        GetAgentOAuthConsentService::class,
        GetAgentTasksService::class,
        GetAuthSessionService::class,
        GetCurrentUserInfoService::class,
        ChangeUserLanguageService::class,
        RecordConsentService::class,
        GetInternalNoteContextService::class,
        GetAgentKnowledgeRelationsService::class,
        ExpandAgentProposalRelationsService::class,
        GetAgentProposalSourceService::class,
        GetAgentKnowledgeSourceService::class,
        GetAgentProposalCandidatesService::class,
        GetAgentKnowledgePageService::class,
        GetAgentKnowledgeCandidatesService::class,
        GetAgentMeetingPageService::class,
        GetAgentMeetingLinksService::class,
        GetAgentAgendaPageService::class,
        GetAgentProposalPageService::class,
        GetAgentTaskPageService::class,
        GetAgentTaskCandidatesService::class,
        GetAgentTranscriptPageService::class,
        GetInternalTranscriptSegmentsService::class,
        GetInternalTranscriptUpdatesService::class,
        GetInternalWorkspaceNotesService::class,
        GetLatestAnalysisService::class,
        GetMeetingAnalysisFlowService::class,
        GetMeetingAnalysisRequestBodyService::class,
        GetMeetingReviewService::class,
        GetMeetingReviewSummaryService::class,
        GetRecordingUsageService::class,
        ListAdminWorkspaceUsageService::class,
        GetNoteService::class,
        GetNoteTidyStatusService::class,
        GetNoteTranscriptService::class,
        GetNotesService::class,
        CreateFeedbackService::class,
        ListAdminFeedbacksService::class,
        ListAdminUsersService::class,
        ListMyFeedbacksService::class,
        MarkFeedbackAnswersSeenService::class,
        RegisterFeedbackAnswerService::class,
        GetNotificationsService::class,
        GetUnreadNotificationCountService::class,
        MarkAllNotificationsReadService::class,
        GetNotificationSettingsService::class,
        ChangeNotificationMutesService::class,
        ChangeNotificationPreferenceService::class,
        ResetNotificationSettingsService::class,
        ChangeMarketingConsentService::class,
        GetMailUnsubscribeService::class,
        UnsubscribeMailService::class,
        GetNoteDeletionReconnectionService::class,
        ReceiveNoteDeletionReconnectionService::class,
        GetProjectKnowledgeChangesService::class,
        GetMeetingRecordChangesService::class,
        GetProjectKnowledgeService::class,
        GetProjectMeetingLinksService::class,
        GetProjectService::class,
        GetProjectTaskRevisionsService::class,
        GetProjectTasksService::class,
        GetProjectsService::class,
        GetProposalChangesService::class,
        GetProposalRevisionsService::class,
        GetProposalsService::class,
        GetRelationEventsService::class,
        GetToolConnectionsService::class,
        GetTranscriptAnalysisRunService::class,
        GetTranscriptAnalysisSnapshotService::class,
        GetTranscriptionSessionService::class,
        GetWorkspaceAgentDelegationsService::class,
        GetWorkspaceGuestsService::class,
        GetWorkspaceTermsService::class,
        GetWorkspaceInvitationsService::class,
        GetWorkspaceMembersService::class,
        GetWorkspaceNotesService::class,
        GetWorkspaceService::class,
        GetWorkspaceTasksService::class,
        GetWorkspacesService::class,
        IntegrationProperties::class,
        LeaveWorkspaceService::class,
        LinkWorkspaceGuestService::class,
        ListProjectKnowledgeService::class,
        LogoutService::class,
        MarkNotificationReadService::class,
        MeetingReviewSuggestionHandler::class,
        NoteAgendasHandler::class,
        PatchMeetingReviewItemHandler::class,
        PatchNoteHandler::class,
        PatchProjectTaskHandler::class,
        PreviewWorkspaceGuestLinkService::class,
        ReadNoteAgendasService::class,
        ReceiveMeetingAnalysisCallbackService::class,
        RefreshTokensService::class,
        RemoveWorkspaceMemberService::class,
        RenameWorkspaceGuestService::class,
        RenameWorkspaceMemberService::class,
        ReplaceNoteGuestParticipantsService::class,
        ReplaceNoteParticipantsService::class,
        ReplacementTargetHandler::class,
        RequestMeetingAnalysisService::class,
        ResolveToolApprovalService::class,
        RevokeAgentDelegationService::class,
        RevokeWorkspaceAgentDelegationService::class,
        SendAgentChatMessageService::class,
        SendNoteResultMailService::class,
        SendNoteShareMailService::class,
        GetNoteShareMailService::class,
        SettleAgentChatTurnHandler::class,
        SettleNoteAgendasService::class,
        SetDemoMeetingDateService::class,
        StartToolConnectionService::class,
        StartTranscriptionSessionService::class,
        UpdateMeetingReviewItemService::class,
        UpdateNoteContextService::class,
        UpdateNoteService::class,
        UpdateProjectService::class,
        UpdateProjectTaskService::class,
        UpdateWorkspaceService::class,
    ],
)
@MockkBean(
    types = [
        DesktopAuthHandler::class,
        DesktopConnectionPort::class,
        RealtimeTicketPort::class,
        DesktopLoginAdmission::class,
        OAuthStateHandler::class,
        AgentChatTurnRepository::class,
        RecordMeetingAnalysisRejectionHandler::class,
        EventStreamRegistry::class,
        OperatorAccessHandler::class,
    ],
    relaxed = true,
)
@MockkBean(name = "agentChatSubscriptionExecutor", types = [TaskExecutor::class])
@MockkSpyBean(types = [MeetingAnalysisCallbackReader::class])
@ActiveProfiles("test")
@EnableConfigurationProperties(
    AuthProperties::class,
    AgentBatchWriteProperties::class,
    UserEventStreamProperties::class,
    BillingProperties::class,
)
@Import(
    SecurityConfig::class,
    ApiLocaleResolver::class,
    GlobalExceptionHandler::class,
    AppResponseWriter::class,
    RestAuthenticationEntryPoint::class,
    RestAccessDeniedHandler::class,
    CookieBearerTokenResolver::class,
    AgentChatStreamPump::class,
    AgentChatTurnMetrics::class,
    AuthCookieWriter::class,
    MeetingReviewResponseAssembler::class,
    MeetingAnalysisCallbackReader::class,
    MeetingAnalysisResponseReader::class,
    NoteDeletionReconnectionJsonCodec::class,
)
abstract class AbstractWebTest {
    @Autowired
    protected lateinit var context: WebApplicationContext

    @Autowired
    protected lateinit var objectMapper: ObjectMapper

    protected lateinit var mockMvc: MockMvc

    @MockkBean
    private lateinit var oauth2AuthenticationSuccessHandler: OAuth2AuthenticationSuccessHandler

    @MockkBean
    private lateinit var oauth2AuthenticationFailureHandler: OAuth2AuthenticationFailureHandler

    @MockkBean
    private lateinit var cookieAuthorizationRequestRepository: HttpCookieOAuth2AuthorizationRequestRepository

    @MockkBean
    private lateinit var clientRegistrationRepository: ClientRegistrationRepository

    @MockkBean
    private lateinit var jwtDecoder: JwtDecoder
}
