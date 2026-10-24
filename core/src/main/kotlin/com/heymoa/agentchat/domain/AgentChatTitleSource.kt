package com.heymoa.agentchat.domain

/**
 * 대화 제목이 어디서 왔나(APP-1431). 바뀌는 방향은 `DEFAULT → QUESTION → AI` 이고 `USER` 는 어디서든 들어가 다시 나가지 않는다.
 * 사용자가 붙인 이름을 첫 질문·AI 제목이 덮지 않게 하는 것이 이 값의 일이다.
 */
enum class AgentChatTitleSource {
    /** `새 대화`. */
    DEFAULT,

    /** 첫 질문에서 범위 칩을 뺀 본문. */
    QUESTION,

    /** 처음 정상 완료된 턴 뒤 ai 가 지은 제목. */
    AI,

    /** 사용자가 지었다. 이후 아무것도 덮지 않는다. */
    USER,
    ;

    companion object {
        /** 자동 제목이 아직 덮어도 되는 출처. 조건부 UPDATE 의 `where` 가 이 집합이다. */
        val REPLACEABLE: List<AgentChatTitleSource> = listOf(DEFAULT, QUESTION)
    }
}
