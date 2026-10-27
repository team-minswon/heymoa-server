package com.heymoa.agentchat.application.dto

import com.fasterxml.jackson.annotation.JsonInclude
import com.heymoa.agentchat.domain.NoteState

/**
 * ai로 나가는 페이로드. 경계를 「스코프 선언」에서 자른다 — 무엇을 통째로 싣고 무엇을
 * 검색할지, 프로젝트를 어떻게 펼칠지는 여기 없다. ai가 바꿔도 server는 안 바뀐다.
 *
 * 범위는 이 턴에 볼 목록이다 — 같은 대화에서 질문마다 범위가 다를 수 있다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AgentChatMessageApiRequest(
    val message: String,
    val workspaceId: String,
    val noteIds: List<String>,
    val projectIds: List<String>,
    val requestedBy: String,
    /**
     * 묻는 사람의 식별자. `requestedBy` 와 쓰임이 다르다 — 저쪽은 프롬프트에 넣는 표시 이름이고
     * 이것은 ai 가 server 의 내부 조회를 되부를 때 실어야 하는 값이다. 그 조회들은 이 값을
     * `WorkspaceAccessHandler.requireMember` 하나에만 써서 묻는 사람이 그 워크스페이스 멤버인지 본다.
     */
    val requestedByUserId: String,
    /**
     * server 가 이 실행에 붙인 턴 id. ai 는 검사하지 않고 로그와 trace 를 잇는 데만 쓴다 —
     * 한 사고를 두 레포의 로그에서 같은 열쇠로 찾기 위한 것이다.
     */
    val turnId: String,
    val toolCredentials: Map<String, String>,
    /** 턴을 만들 때 찍은 노트 상태. 전송 설정이 꺼져 있거나 옛 행이면 null 이라 키가 빠집니다. */
    val noteStates: List<NoteState>? = null,
    /** 턴 시각(`Asia/Seoul` 오프셋이 붙은 ISO-8601). `noteStates` 와 같이 켜고 끕니다. */
    val requestedAt: String? = null,
    val language: String? = null,
)
