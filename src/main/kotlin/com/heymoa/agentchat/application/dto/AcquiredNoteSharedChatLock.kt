package com.heymoa.agentchat.application.dto

import java.time.Instant

/**
 * 동기 단계에서 획득한 입력 잠금을 SSE 중계 스레드로 넘기는 값.
 * 엔티티를 넘기면 트랜잭션 밖 detached 상태로 쓰게 되므로 필요한 값만 담는다.
 *
 * [generation]은 획득 시 계산된 만료 시각으로 잠금 세대 식별자다 — 갱신하면 값이 바뀌므로
 * 이후 해제에는 이 값이 아니라 갱신이 돌려준 세대를 써야 한다.
 */
data class AcquiredNoteSharedChatLock(
    val noteId: String,
    val chatId: String,
    val workspaceId: String,
    val generation: Instant,
)
