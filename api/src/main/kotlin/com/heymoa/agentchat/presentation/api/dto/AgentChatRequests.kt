package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.common.presentation.api.validation.NormalizedNotBlank
import com.heymoa.common.presentation.api.validation.TrimmedSize
import jakarta.validation.constraints.AssertTrue
import jakarta.validation.constraints.Size

/** 어느 워크스페이스인지는 경로가 말한다(`/v1/workspaces/{workspaceId}/agent-chats`). */
data class CreateAgentChatRequest(@field:TrimmedSize(max = AgentChat.MAX_TITLE_LENGTH) val title: String? = null) {
    fun toCommand(): CreateAgentChatCommand = CreateAgentChatCommand(title = title)
}

/**
 * 이름 변경(APP-1431). 한 줄로 접고 양끝 공백을 걷은 뒤 1~100자다. 길이는 새 값에만 본다 — 지금 제목이 더 길어도 된다.
 */
data class RenameAgentChatRequest(
    @field:NormalizedNotBlank @field:TrimmedSize(max = AgentChat.MAX_NAMED_TITLE_LENGTH) val title: String,
)

/**
 * 한 턴. 스코프가 여기 실린다 — 대화가 아니라 메시지가 갖는다.
 *
 * 배열이 원본이다. 그래서 사용자가 본문을 어떻게 편집해도 계약이 안 깨진다.
 *
 * [message]에는 범위를 가리키는 자리가 `@[제목](noteId:…)` 마커로 실린다. 스키마는 강제하지
 * 않는다 — 마커가 없는 문장도 그대로 유효하고(옛 메시지가 그렇다), 서버는 통과만 시킨다.
 * 중복은 [com.heymoa.agentchat.application.ScopeAccessHandler]가 접는다.
 */
data class SendAgentChatMessageRequest(
    @field:NormalizedNotBlank val message: String,
    @field:Size(max = MAX_SCOPE_ITEMS) val noteIds: List<String> = emptyList(),
    @field:Size(max = MAX_SCOPE_ITEMS) val projectIds: List<String> = emptyList(),
) {
    /**
     * null 비교가 무의미해 보이지만 아니다. Jackson 의 코틀린 모듈은 기본값에서
     * `List<String>` 안의 null 원소를 그대로 통과시킨다 — `{"noteIds":[null]}` 이 여기까지 오고,
     * 선언 타입만 믿고 읽으면 400 이어야 할 것이 500 이 된다. 타입으로는 못 막는 자리라
     * 검증으로 막는다.
     */
    @get:AssertTrue(message = "{heymoa.chat.scopeIdBlank}")
    val isScopeIdPresent: Boolean
        @Suppress("SENSELESS_COMPARISON")
        get() = (noteIds + projectIds).all { it != null }

    companion object {
        /**
         * 노트마다 ai가 내부 API를 한 번씩 당기고 그 요약이 컨텍스트 예산을 먹는다.
         * 근거 있는 숫자가 아니다 — "3시간 회의 요약이 몇 자인가"를 재고 다시 정해야 한다.
         */
        const val MAX_SCOPE_ITEMS = 20
    }
}
