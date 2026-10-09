package com.heymoa.agentchat.application.dto

import java.time.Instant

/** 대화 목록의 이어 읽기 위치. 정렬 축 `(updatedAt, chatId)` 내림차순에서 **이보다 뒤**(더 오래된 쪽)부터 읽는다. */
data class AgentChatListCursor(val updatedAt: Instant, val chatId: String)

/**
 * 대화 목록 한 쪽. [hasMore] 는 한 건 더 읽어서 정한다 — 총 개수를 세면 대화가 쌓일수록 매 요청이 전건을 훑는다.
 *
 * [nextCursor] 는 [hasMore] 일 때만 값이 있고, 이 쪽의 **마지막 행의 정렬 키**다.
 */
data class AgentChatListPage(
    val chats: List<AgentChatSummary>,
    val hasMore: Boolean,
    val nextCursor: AgentChatListCursor?,
)
