package com.heymoa.agentchat.application.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentchat.domain.NoteState

/**
 * 재개 요청. 메시지 요청이 받는 것을 전부 다시 받는다 — ai 가 1차에서 붙들어 둔 것이
 * 하나도 없으므로 범위도 크리덴셜도 이 요청이 다시 실어 와야 한다.
 * 질문과 범위는 그 턴의 `USER` 행에서 다시 읽은 값이다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class ResumeApprovalApiRequest(
    val decision: String,
    val message: String,
    val workspaceId: String,
    val noteIds: List<String>,
    val projectIds: List<String>,
    val requestedBy: String,
    /** 표시 이름이 아니라 멤버 확인용 식별자다. 메시지 요청과 같은 뜻이다. */
    val requestedByUserId: String,
    /** 재개도 같은 턴이다. 1차 스트림과 같은 값이 실려야 로그가 한 줄로 이어진다. */
    val turnId: String,
    val toolCredentials: Map<String, String>,
    /** 턴을 만들 때 찍은 노트 상태. 전송 설정이 꺼져 있거나 옛 행이면 null 이라 키가 빠집니다. */
    val noteStates: List<NoteState>? = null,
    /** 턴 시각(`Asia/Seoul` 오프셋이 붙은 ISO-8601). `noteStates` 와 같이 켜고 끕니다. */
    val requestedAt: String? = null,
    val language: String? = null,
)
