package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class AgentChatRepositoryImpl(private val jpaRepository: AgentChatJpaRepository) : AgentChatRepository {
    override fun save(chat: AgentChat): AgentChat = jpaRepository.save(chat)

    override fun findByIdAndUserId(id: String, userId: String): AgentChat? = jpaRepository.findByIdAndUserId(id, userId)

    override fun findActiveByUserIdAndWorkspaceId(userId: String, workspaceId: String): AgentChat? =
        jpaRepository.findByUserIdAndWorkspaceIdAndActiveIsTrue(userId, workspaceId)

    override fun flush() = jpaRepository.flush()

    /**
     * 밀고 나서 **다시 읽어** 천장을 준다. 한 트랜잭션이라 그 사이 다른 발급이 끼어들면
     * 이 SELECT 가 그것까지 반영한 값을 보는데, 그래도 **겹치지 않는다** — 겹칠 수 있는 것은
     * UPDATE 자체이고 그것은 상대 증가라 직렬화된다.
     */
    @Transactional
    override fun allocateSeqBlock(chatId: String, size: Long): Long {
        jpaRepository.allocateSeqBlock(chatId, size, Instant.now())
        return requireNotNull(jpaRepository.findByIdOrNull(chatId)) { "대화를 찾을 수 없습니다: $chatId" }.lastSeq
    }
}
