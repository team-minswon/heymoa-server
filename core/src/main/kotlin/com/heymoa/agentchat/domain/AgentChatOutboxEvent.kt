package com.heymoa.agentchat.domain

/** agentchat 이 아웃박스로 내보내는 이벤트. */
enum class AgentChatOutboxEvent {
    /**
     * 처음 정상 완료된 턴 뒤 AI 제목 한 번(APP-1431). 봉투에는 대화 id(`aggregateId`)와 `turnId` 만 있고, 큐 소비자가 질문·답변을
     * 다시 읽어 ai 를 부른다 — 외부 호출을 정산 트랜잭션 밖으로 빼는 자리다.
     */
    TITLE_REQUESTED,
}
