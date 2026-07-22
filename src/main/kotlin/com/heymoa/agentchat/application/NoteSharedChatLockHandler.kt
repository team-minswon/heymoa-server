package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.note.domain.Note
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

/**
 * 공유 챗봇 입력 잠금 획득/해제. 획득은 노트 행 락(requireNoteMemberForUpdate)으로
 * 같은 노트에 대한 경합을 직렬화한 뒤 챗을 upsert하고, 챗 행 자체를 다시 락(PESSIMISTIC_WRITE)해
 * acquireLock을 적용한다. 해제는 별도 트랜잭션(REQUIRES_NEW)이라 dispatch 도중의 예외/타임아웃과
 * 무관하게 항상 반영된다.
 */
@Component
class NoteSharedChatLockHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val projectRepository: ProjectRepository,
    transactionManager: PlatformTransactionManager,
) {
    // 챗 최초 생성 시도만 별도 트랜잭션에 격리한다 — Postgres는 제약 위반으로 실패한 문장이 있으면
    // 그 트랜잭션 전체가 abort되므로, 같은 트랜잭션 안에서 잡아서 재조회하면 커넥션이 죽는다.
    private val newChatTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    @Transactional
    fun acquire(userId: String, noteId: String): NoteSharedChat {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (!note.isMeetingActive()) throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")

        ensureChatExists(note)
        val chat = requireNotNull(noteSharedChatRepository.findByNoteIdForUpdate(requireNotNull(note.id)))
        chat.acquireLock(userId, Instant.now(), LOCK_TTL_SECONDS)
        return chat
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun release(chatId: String) {
        noteSharedChatRepository.findById(chatId)?.releaseLock()
    }

    private fun ensureChatExists(note: Note) {
        val noteId = requireNotNull(note.id)
        if (noteSharedChatRepository.findByNoteId(noteId) != null) return
        try {
            createInNewTransaction(note)
        } catch (e: DataIntegrityViolationException) {
            if (noteSharedChatRepository.findByNoteId(noteId) == null) throw e
        }
    }

    private fun createInNewTransaction(note: Note) {
        newChatTransaction.executeWithoutResult {
            val project = projectRepository.findById(note.projectId) ?: throw ProjectNotFoundException()
            noteSharedChatRepository.save(NoteSharedChat.create(requireNotNull(note.id), project.workspaceId))
        }
    }

    companion object {
        const val LOCK_TTL_SECONDS = 300L
    }
}
