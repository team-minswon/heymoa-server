package com.heymoa.support.fixture

import com.heymoa.agentchat.application.AgentChatMessageRepository
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.infra.persistence.AgentChatMessageJpaRepository
import org.springframework.stereotype.Component

/**
 * 테스트 준비·확인 코드가 표시용 메시지를 저장하고 읽는 자리다(APP-999). 메시지 모델은 JPA 를 모르므로 Spring Data 저장소를 직접
 * 부르지 않고 포트([AgentChatMessageRepository])를 거친다 — 포트에 없는 목록 조회만 영속 저장소를 쓴다.
 *
 * **`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않는다.
 */
@Component
class AgentChatMessageStore(
    private val messageRepository: AgentChatMessageRepository,
    private val messageJpaRepository: AgentChatMessageJpaRepository,
) {
    fun saveAndFlush(message: AgentChatMessage): AgentChatMessage =
        messageRepository.save(message).also { messageJpaRepository.flush() }

    fun findAll(): List<AgentChatMessage> = messageJpaRepository.findAll().map { it.toDomain() }
}
