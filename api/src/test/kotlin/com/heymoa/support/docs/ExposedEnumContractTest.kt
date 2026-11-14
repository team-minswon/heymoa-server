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

/**
 * 응답 DTO가 타입으로 쓰는 도메인 enum의 값 집합을 계약으로 못박는다(`.claude/rules/api-contract.md` "DTO는 presentation에").
 *
 * DocsTest는 enum 값을 `Enum.entries`에서 뽑아 문서화하므로, 도메인에 값을 추가하거나 이름을 바꾸면
 * **별도의 계약 결정 없이** 생성 OpenAPI와 외부 JSON이 따라 바뀐다. 이 테스트가 그 지점에서 깨져
 * "이건 계약 변경이다"를 드러낸다 — 값을 고칠 때는 web·ai 쪽 영향을 확인하고 여기 목록도 함께 고친다.
 *
 * 순서까지 보는 이유: 생성 스펙의 enum 나열 순서가 선언 순서라 diff에 그대로 나타난다.
 */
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
        // PRO-67 I19: 노트 응답의 자동 종료 정보
        assertThat(names<MeetingEndedBy>()).containsExactly("USER", "SYSTEM")
        assertThat(names<MeetingEndReason>()).containsExactly("PAUSE_TIMEOUT")
        // 요청 multipart 의 `include` 값입니다
        assertThat(names<NoteShareMailInclude>()).containsExactly("AGENDA_LOG", "TRANSCRIPT")
        // 공유 메일 조회 응답의 수신자별 발송 상태입니다
        assertThat(names<NoteShareMailRecipientStatus>()).containsExactly("PENDING", "SENT", "FAILED")
        assertThat(names<AnalysisJobStatus>()).containsExactly("PENDING", "RUNNING", "SUCCEEDED", "FAILED")
        // APP-394: 선언 순서가 요약 응답의 섹션 순서다 — 순서를 바꾸면 화면 순서가 바뀐다.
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
            // APP-531: 워치독이 CLIENT_DISCONNECTED 대신 쓰는 사유 — 원인을 주장하지 않는다. 의도된 계약 변경
            "HEARTBEAT_TIMEOUT",
            // legacy — APP-218에서 생산 경로가 사라졌지만 과거 행이 갖고 있어 값은 남는다.
            "MEETING_PAUSED",
        )
        // APP-1226: 용어 일괄 추가에서 항목마다 들어가지 못한 이유
        assertThat(names<TermRejectReason>()).containsExactly("LIMIT", "TOO_LONG", "BLANK")
        assertThat(names<ToolProvider>()).containsExactly("LINEAR", "GITHUB")
        // APP-801: 외부 에이전트 연결 화면이 상태와 회수 사유를 그린다
        assertThat(names<AgentDelegationStatus>()).containsExactly("ACTIVE", "EXPIRED", "REVOKED")
        // APP-887: refresh 재사용 감지로 끊긴 연결을 화면이 따로 그린다 — 의도된 계약 변경
        assertThat(names<AgentDelegationRevokeReason>())
            .containsExactly("USER", "MEMBERSHIP_ENDED", "REFRESH_TOKEN_REUSED", "AGENT_ACCESS_DISABLED", "ADMIN")
        // APP-886: 연결 목록이 자격 종류(개인 토큰 / OAuth)를 그린다
        assertThat(names<AgentCredentialKind>()).containsExactly("PERSONAL_TOKEN", "OAUTH")
        // APP-1461: 할 일 판 이력이 누가 바꿨는지 싣는다 — web 이 「에이전트가 바꿈」을 그리고 되돌린다
        assertThat(names<ProjectTaskChangeSource>()).containsExactly("MEMBER", "AGENT_CHAT", "EXTERNAL_AGENT")
        // APP-825: 연결 화면의 사용 내역이 성공 여부를 그린다
        assertThat(names<AgentDelegationUsageOutcome>()).containsExactly("SUCCEEDED", "FAILED")
        // APP-498: THINKING 추가 — 생각이 히스토리에 남는다 (03-계약 §5). 의도된 계약 변경
        assertThat(names<AgentChatMessageRole>()).containsExactly("USER", "ASSISTANT", "TOOL", "THINKING")
        // APP-927: 에이전트 쓰기 응답의 target.kind — ai(APP-929)·web(APP-930)이 무엇을 다시 그릴지 가릅니다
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
        // APP-927: 결과 메일 접수 응답의 상태 — 발송이 큐를 거치므로 접수(QUEUED)만 알립니다
        assertThat(names<NoteResultMailResponse.Status>()).containsExactly("QUEUED")
        assertThat(names<WorkspaceMemberRole>()).containsExactly("ADMIN", "MEMBER")
        // APP-148: 이메일 초대 1일 만료로 EXPIRED 추가 — 의도된 계약 변경 (웹 상태 라벨도 함께 반영)
        assertThat(names<WorkspaceInvitationStatus>())
            .containsExactly("PENDING", "ACCEPTED", "DECLINED", "CANCELED", "EXPIRED")
        // APP-1174: 문의 종류 — 웹의 분류 타일과 짝
        assertThat(names<FeedbackKind>()).containsExactly("INCIDENT", "QUESTION", "SUGGESTION", "OTHER", "BILLING")
        // APP-1562: 녹음 사용량 기간의 종류 — FREE 는 달력월 한도, PAID 는 무제한
        assertThat(names<UsagePeriodKind>()).containsExactly("FREE", "PAID")
        // APP-1276: 필수 동의 문서 — 웹의 로그인 동의 체크박스와 짝
        assertThat(names<ConsentDocumentType>()).containsExactly("PRIVACY", "TERMS")
        // APP-1588: 결제자가 떠나 청구가 멈췄다는 알림 — 웹의 알림 줄 문구와 짝
        assertThat(names<NotificationType>()).containsExactly(
            "WORKSPACE_INVITATION",
            "ANALYSIS_READY",
            "INQUIRY_ANSWERED",
            "SUBSCRIPTION_ENDED_UNPAID",
            "SUBSCRIPTION_BILLING_STOPPED",
            // APP-1623: 갱신 거절로 미납 유예가 시작됐다는 알림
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
            // APP-1623: 갱신 거절로 미납 유예가 시작됐다는 알림
            "SUBSCRIPTION_PAYMENT_DECLINED",
        )
        assertThat(names<NotificationChannel>()).containsExactly("WEB", "EMAIL")
        // APP-1337: 알림 목록 필터 — 쪽을 자르기 전에 서버가 거른다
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
        // APP-497: operation 피드는 viewer 채널과 달리 REAFFIRM 을 싣는다 — 그래서 enum 이 갈린다.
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
            // APP-768: ai(APP-600)가 거른 새 명제의 사유. ai DropReason 과 같은 순서 — 의도된 계약 변경
            "SCREENED_ANSWER", "SCREENED_JUDGE", "SCREENED_PRECISION",
            // APP-1482: ai 가 분석하지 못한 구간을 변경 없이 닫는 사유. REJECTED_OUTPUT 으로 구간을 덮는다 — 의도된 계약 변경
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
        // 범위는 요청·응답 양쪽에서 대문자 그대로 나간다. 대화의 성격을 말하던 AgentChatScope 는
        // V30 과 함께 사라졌다 — 대화가 회의록을 소유하지 않으므로 가를 것이 없다.
        assertThat(names<ScopeRefKind>()).containsExactly("NOTE", "PROJECT")
        // 턴 상태는 히스토리 응답의 activeTurn·lastTurn 으로 나간다. WAITING_APPROVAL 은 아직
        // 아무도 세팅하지 않지만(APP-487) 인덱스와 계약에 처음부터 있다 — 나중에 더하면
        // 부분 인덱스를 가는 사이 진입한 턴이 제약 없이 샌다.
        assertThat(names<AgentChatTurnStatus>())
            .containsExactly("IN_PROGRESS", "WAITING_APPROVAL", "COMPLETED", "FAILED", "CANCELLED")
        // 대화 제목의 출처(APP-1431). 값이 DB 체크 제약 `ck_agent_chats_title_source` 와 같아야 한다
        assertThat(names<AgentChatTitleSource>()).containsExactly("DEFAULT", "QUESTION", "AI", "USER")
        // 「다시 시도」 버튼의 근거. ai 의 error.code 를 그대로 안 쓰는 이유는 그쪽 코드 공간이
        // 프롬프트·모델·도구가 늘 때마다 같이 늘어서 화면 분기의 근거로 못 쓰기 때문이다.
        assertThat(names<TurnFailureCode>()).containsExactly(
            "TURN_TIMEOUT",
            "UPSTREAM_ERROR",
            "UPSTREAM_REJECTED",
            // legacy — 승인 만료로 끝난 턴. 새로 만들어지는 경로가 없지만 옛 행이 갖고 있다.
            "APPROVAL_EXPIRED",
            "STREAM_INTERRUPTED",
            "CAPACITY_EXCEEDED",
            // ai 가 배포·재시작으로 턴을 멈춘다고 알렸다(APP-857). 같은 요청을 다시 보내도 된다.
            "SERVICE_RESTARTING",
            "INTERNAL_ERROR",
        )
        // 결제(PRO-75). web 이 화면 분기·문구를 이 값으로 고른다
        // 배포 전(2026-11-12) 도달할 수 없는 값(PAST_DUE·RETRY_PAYMENT·LEGACY_ACCESS·TEST·TOSS)을 지우고 GRACE→RENEWAL_PENDING, USER→OPERATOR 로 바꿨다
        // APP-1623: 갱신 거절 뒤 3일 미납 유예로 PAST_DUE 를 다시 넣었다
        assertThat(names<SubscriptionStatus>()).containsExactly("FREE", "ACTIVE", "PAST_DUE", "ENDED")
        assertThat(names<SubscriptionClosedReason>()).containsExactly("REFUNDED", "EXPIRED", "UNPAID")
        assertThat(names<AttemptStatus>()).containsExactly("PENDING", "PROCESSING", "UNKNOWN", "SUCCEEDED", "FAILED")
        // APP-1600 카드 정보를 서버가 받아 빌키를 발급하며 복귀 확인(AUTHORIZED)·회복 불가(ISSUE_UNRECOVERABLE)를 지웠다. ISSUE_UNKNOWN 은 닫힌 상태다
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
