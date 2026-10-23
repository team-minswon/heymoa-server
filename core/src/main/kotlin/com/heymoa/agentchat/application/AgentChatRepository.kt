package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import java.time.Instant

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findById(id: String): AgentChat?

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /** 삭제가 잡는다. 자식을 쓰는 길의 [lockForKeyShare] 와 직렬화한다(APP-1409). */
    fun findByIdAndUserIdForUpdate(id: String, userId: String): AgentChat?

    /**
     * 대화 행을 `FOR KEY SHARE` 로 잡는다. 턴·메시지·승인을 쓰는 트랜잭션이 자식 행보다 먼저 부른다 — 삭제(`FOR UPDATE`)와만
     * 직렬화하고 서로는 막지 않는다. 대화가 지워졌으면 false.
     */
    fun lockForKeyShare(id: String): Boolean

    /**
     * 그 노트에 딸린 대화를 id 순으로 `FOR UPDATE` 로 잠가 읽는다 — 질문이 하나 이상이고 모든 질문의 범위가 정확히 그 노트 하나인
     * 대화(APP-1409, [AgentChatNoteDeletionCleanup]). 노트가 속한 워크스페이스의 대화만 본다.
     */
    fun findAllOnlyAboutNoteForUpdate(noteId: String, projectId: String): List<AgentChat>

    /** 메시지·턴·승인은 FK CASCADE 로 함께 사라진다. */
    fun deleteAll(ids: Collection<String>)

    /**
     * 마지막 활동 시각을 민다. 목록 정렬이 참이 되는 자리다 — 메시지도 턴도 다른 표라 대화 행을
     * 건드리는 것이 이것뿐이다.
     */
    fun touch(chatId: String, now: Instant)
}
