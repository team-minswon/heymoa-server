package com.heymoa.support.docs

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.contextclassification.application.dto.ContextCandidateOperation
import com.heymoa.contextclassification.application.dto.ContextCandidateRevisionSource
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.domain.ContextCandidateCloseReason
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.presentation.api.dto.ContextClassificationApplyStatus
import com.heymoa.integration.domain.ToolProvider
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.notification.domain.NotificationType
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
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
        assertThat(names<MeetingStatus>()).containsExactly("NOT_STARTED", "IN_PROGRESS", "PAUSED", "ENDED")
        assertThat(names<AnalysisJobStatus>()).containsExactly("PENDING", "RUNNING", "SUCCEEDED", "FAILED")
        // APP-394: 선언 순서가 요약 응답의 섹션 순서다 — 순서를 바꾸면 화면 순서가 바뀐다.
        assertThat(names<MeetingItemKind>()).containsExactly("OVERVIEW", "ACTION_ITEM", "DECISION")
        assertThat(names<TranscriptionSessionStatus>()).containsExactly("READY", "ACTIVE", "COMPLETED", "INTERRUPTED")
        assertThat(names<TranscriptionSessionEndReason>()).containsExactly(
            "READY_TIMEOUT",
            "CLIENT_DISCONNECTED",
            "CLIENT_PROTOCOL_ERROR",
            "STT_PROVIDER_ERROR",
            "INTERNAL_ERROR",
            "MEETING_ENDED",
            // legacy — APP-218에서 생산 경로가 사라졌지만 과거 행이 갖고 있어 값은 남는다.
            "MEETING_PAUSED",
        )
        assertThat(names<ToolProvider>()).containsExactly("LINEAR", "GITHUB")
        assertThat(names<AgentChatMessageRole>()).containsExactly("USER", "ASSISTANT", "TOOL")
        assertThat(names<NoteSharedChatMessageRole>()).containsExactly("USER", "ASSISTANT", "TOOL")
        assertThat(names<WorkspaceMemberRole>()).containsExactly("ADMIN", "MEMBER")
        // APP-148: 이메일 초대 1일 만료로 EXPIRED 추가 — 의도된 계약 변경 (웹 상태 라벨도 함께 반영)
        assertThat(names<WorkspaceInvitationStatus>())
            .containsExactly("PENDING", "ACCEPTED", "DECLINED", "CANCELED", "EXPIRED")
        assertThat(names<NotificationType>()).containsExactly("WORKSPACE_INVITATION")
        assertThat(names<ContextCandidateKind>()).containsExactly(
            "AGENDA",
            "DECISION",
            "ACTION_ITEM",
            "ISSUE",
            "QUESTION",
            "STATUS_REPORT",
            "INSIGHT",
        )
        assertThat(names<ContextCandidateStatus>()).containsExactly("OPEN", "CLOSED")
        assertThat(names<ContextCandidateCloseReason>()).containsExactly("RETRACTED", "RESOLVED")
        assertThat(names<ContextCandidateOperation>())
            .containsExactly("CREATE", "AMEND", "CORRECT", "RETRACT", "RESOLVE")
            .doesNotContain("REAFFIRM")
        assertThat(names<ContextCandidateRevisionSource>()).containsExactly("LIVE")
        assertThat(names<ContextEvidenceRole>())
            .containsExactly("SUPPORTS", "REFUTES", "CONDITIONS", "RETRACTS", "REFERENCES")
        assertThat(names<ContextClassificationApplyStatus>()).containsExactly("APPLIED", "PARTIAL_RECORDED")
        assertThat(names<ContextClassificationRunStatus>())
            .containsExactly(
                "IN_PROGRESS",
                "APPLIED",
                "PARTIAL_RECORDED",
                "REJECTED_OUTPUT",
                "REJECTED_STALE",
                "REJECTED_INVALID",
            )
        assertThat(names<ContextLineSource>()).containsExactly("WINDOW", "BATCH")
        assertThat(names<ContextShortlistChannel>()).containsExactly("RECENT", "KIND_LEXICAL", "HYBRID")
        // scope만 소문자로 직렬화된다(AgentChatResponse.from, ?scope= 파라미터) — 노출 형태로 못박는다.
        assertThat(names<AgentChatScope>().map { it.lowercase() }).containsExactly("workspace", "note")
    }

    private inline fun <reified T : Enum<T>> names(): List<String> = enumValues<T>().map { it.name }
}
