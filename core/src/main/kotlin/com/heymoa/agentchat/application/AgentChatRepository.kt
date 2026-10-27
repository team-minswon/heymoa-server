package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.shared.domain.Language
import java.time.Instant

interface AgentChatRepository {
    fun save(chat: AgentChat): AgentChat

    fun findById(id: String): AgentChat?

    fun findByIdAndUserId(id: String, userId: String): AgentChat?

    /** 첫 메시지와 같은 트랜잭션에서 미확정(NULL) 대화에만 언어를 기록합니다. 이후에는 바꾸지 않습니다. */
    fun initializeLanguage(chatId: String, language: Language)

    /**
     * 대화 행을 `FOR KEY SHARE` 로 잡는다. 턴·메시지·승인을 쓰는 트랜잭션이 자식 행보다 먼저 부른다 — 삭제(`FOR UPDATE`)와만
     * 직렬화하고 서로는 막지 않는다. 대화가 지워졌으면 false.
     */
    fun lockForKeyShare(id: String): Boolean

    /**
     * [target] 이 고른 대화를 id 순으로 `FOR UPDATE` 로 잠가 읽는다. 삭제([AgentChatDeletionHandler])만 부른다 — 자식을 쓰는 길의
     * [lockForKeyShare] 와 직렬화한다(APP-1409·1415).
     */
    fun lockForDeletion(target: AgentChatDeletionTarget): List<AgentChat>

    /** 메시지·턴·승인은 FK CASCADE 로 함께 사라진다. */
    fun deleteAll(ids: Collection<String>)

    /**
     * 마지막 활동 시각을 민다. 목록 정렬이 참이 되는 자리다 — 메시지도 턴도 다른 표라 대화 행을
     * 건드리는 것이 이것뿐이다.
     */
    fun touch(chatId: String, now: Instant)

    /**
     * 출처가 [onlyIfSourceIn] 일 때만 제목을 바꾼다(APP-1431). 첫 질문·AI 제목이 그 사이 사용자가 바꾼 이름을 덮지 않게 하는 자리다.
     * 정렬 시각(`updated_at`)은 안 건드린다. 바꿨으면 true — 대화가 지워졌거나 출처가 달라졌으면 false.
     */
    fun replaceTitle(
        chatId: String,
        title: String,
        source: AgentChatTitleSource,
        onlyIfSourceIn: Collection<AgentChatTitleSource>,
    ): Boolean

    /** 사용자 이름 변경. 정렬 시각은 안 건드린다. 내 대화가 아니거나 없으면 false. */
    fun rename(chatId: String, userId: String, title: String): Boolean

    /**
     * AI 제목 요청 표식을 찍는다. 아직 안 찍었고 출처가 자동 제목일 때만이다 — 대화당 요청은 한 번이다. 찍었으면 true.
     */
    fun markTitleAiRequested(chatId: String, now: Instant): Boolean
}
