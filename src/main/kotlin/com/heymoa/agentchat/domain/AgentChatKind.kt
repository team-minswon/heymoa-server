package com.heymoa.agentchat.domain

/**
 * 개인 챗봇인가 노트 공유 챗봇인가. AI가 scope와 조합해 profile을 고르고, 그 profile이 도구 범위를
 * 정한다 — (SHARED, NOTE)만 도구를 가진 회의 진행 보조다. scope만으로는 갈리지 않는다:
 * 노트 스코프 개인 챗봇도 공유 챗봇도 scope=note로 나간다.
 */
enum class AgentChatKind {
    PERSONAL,
    SHARED,
}
