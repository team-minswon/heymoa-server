package com.heymoa.agentchat.application

/** heymoa-ai 에 대화 제목 하나를 묻는다(APP-1431). 구현은 infra/ai 의 `AgentChatTitleAiClient` 다. */
interface AgentChatTitlePort {
    /**
     * 지은 제목. ai 가 짓지 못했다고 거절하면(422) null 이다 — 다시 물어도 답이 같으니 부르는 쪽은 포기한다.
     * 닿지 않거나 5xx 면 던진다 — 큐가 재배달한다.
     */
    fun generate(question: String, answer: String): String?
}
