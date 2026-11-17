package com.heymoa.support.docs

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.AgentWriteTargetKind
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentcontext.application.dto.MeetingLinkReadPhase
import com.heymoa.agentdelegation.domain.AgentCredentialKind
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.agentdelegation.domain.AgentDelegationStatus
import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.AssigneeType
import com.heymoa.analysis.domain.MeetingAnalysisStatus
import com.heymoa.analysis.domain.MeetingEvaluationAxis
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.domain.MeetingRegionStatus
import com.heymoa.analysis.domain.MeetingRelationJudgment
import com.heymoa.analysis.domain.MeetingReviewSummaryStatus
import com.heymoa.analysis.domain.MeetingSuggestionDecision
import com.heymoa.auth.presentation.api.dto.AuthSessionState
import com.heymoa.billing.application.dto.BillingAction
import com.heymoa.billing.application.dto.ChargeResolution
import com.heymoa.billing.application.dto.RefundResolution
import com.heymoa.billing.application.dto.SetupProgress
import com.heymoa.billing.application.dto.SetupStage
import com.heymoa.billing.domain.AttemptStatus
import com.heymoa.billing.domain.BillingOperatorActionKind
import com.heymoa.billing.domain.BillingReviewKind
import com.heymoa.billing.domain.CycleKind
import com.heymoa.billing.domain.CycleStatus
import com.heymoa.billing.domain.GrantSourceKind
import com.heymoa.billing.domain.RefundOrigin
import com.heymoa.billing.domain.RefundStatus
import com.heymoa.billing.domain.SetupPurpose
import com.heymoa.billing.domain.SetupStatus
import com.heymoa.billing.domain.SubscriptionClosedReason
import com.heymoa.billing.domain.SubscriptionStatus
import com.heymoa.billing.domain.TestPaymentNotice
import com.heymoa.billing.domain.UsagePeriodKind
import com.heymoa.feedback.domain.FeedbackKind
import com.heymoa.note.domain.MeetingEndReason
import com.heymoa.note.domain.MeetingEndedBy
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.NoteShareMailInclude
import com.heymoa.note.domain.NoteShareMailRecipientStatus
import com.heymoa.note.presentation.api.dto.NoteResultMailResponse
import com.heymoa.notification.application.dto.NotificationFilter
import com.heymoa.notification.domain.NotificationChannel
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.notification.domain.NotificationType
import com.heymoa.project.application.dto.KnowledgeTraversalStop
import com.heymoa.project.application.dto.NoteDeletionReconnectionResult
import com.heymoa.project.application.dto.RelationDirection
import com.heymoa.project.domain.ProjectRelationJudgment
import com.heymoa.project.domain.ProjectTaskChangeSource
import com.heymoa.proposal.domain.RelationAppendStatus
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventRejectReason
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.operation.ProposalOperations
import com.heymoa.shared.domain.BillingProvider
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.KnowledgeTaskStatus
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalCloseReason
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalRevisionSource
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.TermRejectReason
import com.heymoa.shared.domain.ToolProvider
import com.heymoa.shared.domain.TranscriptAnalysisApplyStatus
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.domain.TranscriptionSessionStatus
import com.heymoa.transcription.domain.TranscriptGap
import com.heymoa.user.domain.ConsentDocumentType
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExposedEnumContractTest {
    @Test
    fun `외부에 노출되는 도메인 enum의 값 집합은 계약이다`() {
        assertThat(AuthSessionState.entries.map { it.value })
            .containsExactly("authenticated", "anonymous", "refresh_required")
        assertThat(
            names<MeetingAnalysisRegion>(),
        ).containsExactly("RELATIONS", "EVALUATION", "SUMMARY", "ITEM_ENRICHMENT")
        assertThat(names<MeetingAnalysisStatus>()).containsExactly("ACCEPTED", "RUNNING", "TERMINAL")
        assertThat(names<MeetingRegionStatus>()).containsExactly("PENDING", "SUCCEEDED", "FAILED")
        assertThat(names<NoteDeletionReconnectionResult.Status>()).containsExactly("SUCCEEDED", "FAILED")
        assertThat(names<MeetingAnalysisRegionState>()).containsExactly("PENDING", "SUCCEEDED", "FAILED", "SKIPPED")
        assertThat(names<MeetingRelationJudgment>()).containsExactly("PROPOSED", "UNCERTAIN")
        assertThat(names<MeetingEvaluationAxis>())
            .containsExactly("DECISION_CLARITY", "ACTION_SPECIFICITY", "REMAINING_QUESTIONS")
        assertThat(names<MeetingAnalysisFlowStatus>()).containsExactly(
            "NOT_APPLICABLE",
            "DIARIZING",
            "NOT_REQUESTED",
            "ANALYZING",
            "ANALYSIS_FAILED",
            "REVIEWABLE",
            "CONFIRMED",
        )
        assertThat(names<MeetingReviewSummaryStatus>()).containsExactly("SUCCEEDED", "FAILED", "NOT_AVAILABLE")
        assertThat(names<MeetingSuggestionDecision>()).containsExactly("END", "KEEP", "APPLIED", "APPLY")

        assertThat(names<KnowledgeTaskStatus>()).containsExactly("OPEN", "COMPLETED", "CANCELLED")
        assertThat(names<AssigneeType>()).containsExactly("USER", "GUEST", "SPEAKER_LABEL")
        assertThat(names<MeetingLinkReadPhase>()).containsExactly("RELATIONS", "SUMMARY", "LINKS")
        assertThat(names<KnowledgeTraversalStop>()).containsExactly(
            "EXHAUSTED",
            "DEPTH",
            "LIMIT",
            "TARGET_FOUND",
            "NODE_LIMIT",
            "QUERY_LIMIT",
            "TIME_LIMIT",
        )
        assertThat(names<RelationDirection>()).containsExactly("OUTGOING", "INCOMING", "BOTH")
        assertThat(names<ProjectRelationJudgment>()).containsExactly("PROPOSED", "UNCERTAIN")
        assertThat(names<MeetingStatus>()).containsExactly("NOT_STARTED", "IN_PROGRESS", "PAUSED", "ENDED")
        assertThat(names<MeetingEndedBy>()).containsExactly("USER", "SYSTEM")
        assertThat(names<MeetingEndReason>()).containsExactly("PAUSE_TIMEOUT")
        assertThat(names<NoteShareMailInclude>()).containsExactly("AGENDA_LOG", "TRANSCRIPT")
        assertThat(names<NoteShareMailRecipientStatus>()).containsExactly("PENDING", "SENT", "FAILED")
        assertThat(names<AnalysisJobStatus>()).containsExactly("PENDING", "RUNNING", "SUCCEEDED", "FAILED")
        assertThat(names<MeetingItemKind>()).containsExactly("OVERVIEW", "ACTION_ITEM", "DECISION")
        assertThat(names<TranscriptionSessionStatus>()).containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        assertThat(names<TranscriptGap.Kind>()).containsExactly("TRIM", "NOT_SENT", "UNANSWERED")
        assertThat(names<TranscriptionSessionEndReason>()).containsExactly(
            "READY_TIMEOUT",
            "CLIENT_DISCONNECTED",
            "CLIENT_PROTOCOL_ERROR",
            "STT_PROVIDER_ERROR",
            "INTERNAL_ERROR",
            "MEETING_ENDED",
            "HEARTBEAT_TIMEOUT",
            "MEETING_PAUSED",
        )
        assertThat(names<TermRejectReason>()).containsExactly("LIMIT", "TOO_LONG", "BLANK")
        assertThat(names<ToolProvider>()).containsExactly("LINEAR", "GITHUB")
        assertThat(names<AgentDelegationStatus>()).containsExactly("ACTIVE", "EXPIRED", "REVOKED")
        assertThat(names<AgentDelegationRevokeReason>())
            .containsExactly("USER", "MEMBERSHIP_ENDED", "REFRESH_TOKEN_REUSED", "AGENT_ACCESS_DISABLED", "ADMIN")
        assertThat(names<AgentCredentialKind>()).containsExactly("PERSONAL_TOKEN", "OAUTH")
        assertThat(names<ProjectTaskChangeSource>()).containsExactly("MEMBER", "AGENT_CHAT", "EXTERNAL_AGENT")
        assertThat(names<AgentDelegationUsageOutcome>()).containsExactly("SUCCEEDED", "FAILED")
        assertThat(names<AgentChatMessageRole>()).containsExactly("USER", "ASSISTANT", "TOOL", "THINKING")
        assertThat(names<AgentWriteTargetKind>()).containsExactly(
            "NOTE",
            "AGENDA",
            "NOTE_PARTICIPANTS",
            "MEETING_REVIEW",
            "REVIEW_ITEM",
            "TASK",
            "SPEAKERS",
            "SEGMENT",
            "NOTIFICATION",
            "RESULT_MAIL",
        )
        assertThat(names<NoteResultMailResponse.Status>()).containsExactly("QUEUED")
        assertThat(names<WorkspaceMemberRole>()).containsExactly("ADMIN", "MEMBER")
        assertThat(names<WorkspaceInvitationStatus>())
            .containsExactly("PENDING", "ACCEPTED", "DECLINED", "CANCELED", "EXPIRED")
        assertThat(names<FeedbackKind>()).containsExactly("INCIDENT", "QUESTION", "SUGGESTION", "OTHER", "BILLING")
        assertThat(names<UsagePeriodKind>()).containsExactly("FREE", "PAID")
        assertThat(names<ConsentDocumentType>()).containsExactly("PRIVACY", "TERMS")
        assertThat(names<NotificationType>()).containsExactly(
            "WORKSPACE_INVITATION",
            "ANALYSIS_READY",
            "INQUIRY_ANSWERED",
            "SUBSCRIPTION_ENDED_UNPAID",
            "SUBSCRIPTION_BILLING_STOPPED",
            "SUBSCRIPTION_PAYMENT_DECLINED",
        )
        assertThat(names<NotificationKind>()).containsExactly(
            "WORKSPACE_INVITATION",
            "ANALYSIS_READY",
            "MEETING_PAUSED_REMINDER",
            "MEETING_AUTO_ENDED",
            "INQUIRY_ANSWERED",
            "SUBSCRIPTION_ENDED_UNPAID",
            "SUBSCRIPTION_BILLING_STOPPED",
            "SUBSCRIPTION_PAYMENT_DECLINED",
        )
        assertThat(names<NotificationChannel>()).containsExactly("WEB", "EMAIL")
        assertThat(names<NotificationFilter>()).containsExactly("ALL", "UNREAD", "ACTION_REQUIRED")
        assertThat(names<ProposalKind>()).containsExactly(
            "AGENDA",
            "DECISION",
            "ACTION_ITEM",
            "ISSUE",
            "QUESTION",
            "STATUS_REPORT",
            "INSIGHT",
        )
        assertThat(names<ProposalStatus>()).containsExactly("OPEN", "CLOSED")
        assertThat(names<RelationEventType>())
            .containsExactly("ASSERTED", "INVALIDATED", "WITHDRAWN", "FLAGGED", "DIFF_FOR_REVIEW")
        assertThat(names<RelationEventActor>()).containsExactly("AI", "USER")
        assertThat(names<RelationAppendStatus>()).containsExactly("APPLIED", "REJECTED")
        assertThat(names<RelationEventRejectReason>()).containsExactly("UNKNOWN_REVISION", "SAME_PROPOSAL")
        assertThat(names<ProposalCloseReason>()).containsExactly("RETRACTED", "RESOLVED")
        assertThat(names<ProposalOperationKind>())
            .containsExactly("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE")
            .doesNotContain("REAFFIRM")
        assertThat(ProposalOperations.all.map { it.name })
            .containsExactly("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE", "REAFFIRM")
        assertThat(names<ProposalRevisionSource>()).containsExactly("LIVE")
        assertThat(names<CitationRole>())
            .containsExactly("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES")
        assertThat(names<TranscriptAnalysisApplyStatus>()).containsExactly("APPLIED", "PARTIAL_RECORDED")
        assertThat(names<TranscriptAnalysisDropReason>()).containsExactly(
            "SCHEMA_INVALID", "UNKNOWN_LINE", "INVALID_LINE_SOURCE", "UNKNOWN_ORDINAL", "CLOSED_TARGET",
            "INVALID_TARGET_KIND", "INVALID_TARGET_REVISION", "DUPLICATE_TARGET", "INVALID_EVIDENCE_ROLE",
            "OPERATION_INVARIANT", "SEMANTIC_UNIT_LIMIT", "AGENDA_OUT_OF_WINDOW",
            "SCREENED_ANSWER", "SCREENED_JUDGE", "SCREENED_PRECISION",
            "UNPROCESSABLE", "UNKNOWN",
        )
        assertThat(names<TranscriptAnalysisRunStatus>())
            .containsExactly(
                "IN_PROGRESS",
                "APPLIED",
                "PARTIAL_RECORDED",
                "REJECTED_OUTPUT",
                "REJECTED_INVALID",
            )
        assertThat(names<ScopeRefKind>()).containsExactly("NOTE", "PROJECT")
        assertThat(names<AgentChatTurnStatus>())
            .containsExactly("IN_PROGRESS", "WAITING_APPROVAL", "COMPLETED", "FAILED", "CANCELLED")
        assertThat(names<AgentChatTitleSource>()).containsExactly("DEFAULT", "QUESTION", "AI", "USER")
        assertThat(names<TurnFailureCode>()).containsExactly(
            "TURN_TIMEOUT",
            "UPSTREAM_ERROR",
            "UPSTREAM_REJECTED",
            "APPROVAL_EXPIRED",
            "STREAM_INTERRUPTED",
            "CAPACITY_EXCEEDED",
            "SERVICE_RESTARTING",
            "INTERNAL_ERROR",
        )
        assertThat(names<SubscriptionStatus>()).containsExactly("FREE", "ACTIVE", "PAST_DUE", "ENDED")
        assertThat(names<SubscriptionClosedReason>()).containsExactly("REFUNDED", "EXPIRED", "UNPAID")
        assertThat(names<AttemptStatus>()).containsExactly("PENDING", "PROCESSING", "UNKNOWN", "SUCCEEDED", "FAILED")
        assertThat(names<SetupStatus>()).containsExactly(
            "CREATED",
            "ISSUING",
            "ISSUED",
            "ISSUE_REJECTED",
            "ISSUE_UNKNOWN",
            "CANCELED",
            "EXPIRED",
        )
        assertThat(names<SetupPurpose>()).containsExactly("PURCHASE", "REPLACE")
        assertThat(names<SetupStage>()).containsExactly(
            "CARD_AUTH_REQUIRED",
            "BILLING_KEY",
            "PAYMENT",
            "ACCESS",
            "COMPLETED",
            "CLOSED",
            "ACCESS_LOST",
        )
        assertThat(names<SetupProgress>()).containsExactly(
            "WAITING",
            "PROCESSING",
            "UNKNOWN",
            "DECLINED",
            "ACTION_REQUIRED",
            "COMPLETED",
            "CANCELED",
            "EXPIRED",
        )
        assertThat(names<BillingAction>()).containsExactly(
            "START_PURCHASE",
            "CONTINUE_SETUP",
            "CANCEL_SETUP",
            "REFRESH_STATUS",
            "CANCEL_SUBSCRIPTION",
            "RESUME_SUBSCRIPTION",
            "CHANGE_CARD",
            "DELETE_PAYMENT_METHOD",
        )
        assertThat(names<CycleKind>()).containsExactly("PURCHASE", "RENEWAL")
        assertThat(names<CycleStatus>()).containsExactly("OPEN", "PAID", "ABANDONED", "REFUNDED")
        assertThat(names<RefundStatus>()).containsExactly("PENDING", "PROCESSING", "UNKNOWN", "SUCCEEDED", "FAILED")
        assertThat(names<RefundOrigin>()).containsExactly("OPERATOR", "RECONCILIATION", "COMPENSATION")
        assertThat(names<GrantSourceKind>()).containsExactly("FREE", "PAID", "RENEWAL_PENDING")
        assertThat(names<TestPaymentNotice>()).containsExactly("SIMULATED_NO_CHARGE")
        assertThat(names<BillingProvider>()).containsExactly("FAKE", "NICEPAY")
        assertThat(
            names<BillingReviewKind>(),
        ).containsExactly("ATTEMPT", "REFUND", "REMOTE_TRANSACTION", "KEY_DELETION")
        assertThat(names<BillingOperatorActionKind>()).containsExactly(
            "ATTEMPT_APPROVED",
            "ATTEMPT_NOT_APPROVED",
            "REFUND_COMPLETED",
            "REFUND_NOT_COMPLETED",
            "ACKNOWLEDGE",
            "REQUEST_REFUND",
        )
        assertThat(names<ChargeResolution>()).containsExactly("APPROVED", "NOT_APPROVED")
        assertThat(names<RefundResolution>()).containsExactly("COMPLETED", "NOT_COMPLETED")
    }

    private inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }
}
