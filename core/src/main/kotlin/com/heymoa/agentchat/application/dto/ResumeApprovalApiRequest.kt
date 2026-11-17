package com.heymoa.agentchat.application.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentchat.domain.NoteState

@JsonInclude(JsonInclude.Include.NON_NULL)
data class ResumeApprovalApiRequest(
    val decision: String,
    val message: String,
    val workspaceId: String,
    val noteIds: List<String>,
    val projectIds: List<String>,
    val requestedBy: String,
    /** 표시 이름(`requestedBy`)이 아니라 ai 가 server 내부 조회를 되부를 때 싣는 멤버 확인용 식별자입니다. */
    val requestedByUserId: String,
    val turnId: String,
    val toolCredentials: Map<String, String>,
    /** 전송 설정이 꺼져 있거나 옛 행이면 null 이라 키가 빠집니다. */
    val noteStates: List<NoteState>? = null,
    /** `Asia/Seoul` 오프셋이 붙은 ISO-8601. `noteStates` 와 같이 켜고 끕니다. */
    val requestedAt: String? = null,
    val language: String? = null,
)
