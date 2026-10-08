package com.heymoa.support.fixture

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.infra.persistence.AgentChatJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 대화를 저장하고 읽는 자리다(APP-999). 대화 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지 않고
 * 포트([AgentChatRepository])를 거친다 — 포트에 없는 id 삭제·flush 만 영속 저장소를 쓴다.
 *
 * **`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 */
@Component
class AgentChatStore(
    private val chatRepository: AgentChatRepository,
    private val chatJpaRepository: AgentChatJpaRepository,
) {
    fun saveAndFlush(chat: AgentChat): AgentChat = chatRepository.save(chat).also { chatJpaRepository.flush() }

    fun findById(id: String): Optional<AgentChat> = Optional.ofNullable(chatRepository.findById(id))

    fun findByIdOrNull(id: String): AgentChat? = chatRepository.findById(id)

    fun findAll(): List<AgentChat> = chatJpaRepository.findAll().map { it.toDomain() }

    fun deleteById(id: String) = chatJpaRepository.deleteById(id)

    fun flush() = chatJpaRepository.flush()
}
