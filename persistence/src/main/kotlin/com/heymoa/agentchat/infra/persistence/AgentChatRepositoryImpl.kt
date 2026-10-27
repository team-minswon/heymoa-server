package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.application.AgentChatDeletionTarget
import com.heymoa.agentchat.application.AgentChatRepository
import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.shared.domain.Language
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Repository
class AgentChatRepositoryImpl(private val jpaRepository: AgentChatJpaRepository) : AgentChatRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값(제목)만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 같은 트랜잭션에서 이미 읽은 행이면 그 인스턴스를 그대로 갱신한다.
     */
    override fun save(chat: AgentChat): AgentChat {
        val entity = chat.id
            ?.let { id -> requireNotNull(jpaRepository.findByIdOrNull(id)) { "대화가 없습니다: id=$id" } }
            ?.also { it.reflect(chat) }
            ?: AgentChatEntity.from(chat)
        return jpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): AgentChat? = jpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdAndUserId(id: String, userId: String): AgentChat? =
        jpaRepository.findByIdAndUserId(id, userId)?.toDomain()

    override fun lockForKeyShare(id: String): Boolean = jpaRepository.lockForKeyShare(id) != null

    override fun initializeLanguage(chatId: String, language: Language) {
        jpaRepository.initializeLanguage(chatId, language.code)
    }

    /** 고르는 규칙은 [AgentChatDeletionTarget] 이 정본이다. 잠금은 모두 id 순 `FOR UPDATE` 다. */
    override fun lockForDeletion(target: AgentChatDeletionTarget): List<AgentChat> = when (target) {
        is AgentChatDeletionTarget.One -> listOfNotNull(jpaRepository.lockMine(target.chatId, target.userId))

        is AgentChatDeletionTarget.OnlyAboutNote -> jpaRepository.lockOnlyAboutNote(target.noteId, target.projectId)

        is AgentChatDeletionTarget.OnlyAboutProject ->
            jpaRepository.lockOnlyAboutProject(target.projectId, target.workspaceId)

        is AgentChatDeletionTarget.OwnedIn -> jpaRepository.lockOwnedIn(target.userId, target.workspaceId)

        is AgentChatDeletionTarget.AllIn -> jpaRepository.lockAllIn(target.workspaceId)

        is AgentChatDeletionTarget.AllOf -> jpaRepository.lockAllOf(target.userId)
    }.map { it.toDomain() }

    override fun deleteAll(ids: Collection<String>) {
        if (ids.isNotEmpty()) jpaRepository.deleteAllByIdInBatch(ids)
    }

    @Transactional
    override fun touch(chatId: String, now: Instant) {
        jpaRepository.touch(chatId, now)
    }

    @Transactional
    override fun replaceTitle(
        chatId: String,
        title: String,
        source: AgentChatTitleSource,
        onlyIfSourceIn: Collection<AgentChatTitleSource>,
    ): Boolean = jpaRepository.replaceTitle(chatId, title, source, onlyIfSourceIn) > 0

    @Transactional
    override fun rename(chatId: String, userId: String, title: String): Boolean =
        jpaRepository.rename(chatId, userId, title, AgentChatTitleSource.USER) > 0

    @Transactional
    override fun markTitleAiRequested(chatId: String, now: Instant): Boolean =
        jpaRepository.markTitleAiRequested(chatId, now) > 0
}
