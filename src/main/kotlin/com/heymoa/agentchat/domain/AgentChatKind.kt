package com.heymoa.agentchat.domain

/**
 * 개인 챗봇인가 노트 공유 챗봇인가. scope만으로는 갈리지 않는다 — 둘 다 scope=NOTE로 온다.
 * heymoa-ai가 (chatKind, scope) 조합으로 agent profile을 고른다.
 */
enum class AgentChatKind {
    PERSONAL,
    SHARED,
}
