package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 공유 챗봇 입력 잠금 획득/해제. 획득은 노트 행 락(requireNoteMemberForUpdate)으로 같은 노트에 대한
 * 경합을 직렬화한다 — 이 락이 이미 챗 upsert 경합을 막으므로 챗 조회 실패 시 별도 재시도 없이 곧장
 * save한다. 이어서 챗 행 자체도 락(findByNoteIdForUpdate, PESSIMISTIC_WRITE)해 acquireLock을 적용한다.
 */
@Component
class NoteSharedChatLockHandler(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val projectRepository: ProjectRepository,
) {
    @Transactional
    fun acquire(userId: String, noteId: String): NoteSharedChat {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        if (!note.isMeetingActive()) throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")

        val chat = noteSharedChatRepository.findByNoteIdForUpdate(noteId)
            ?: noteSharedChatRepository.save(
                NoteSharedChat.create(
                    noteId,
                    projectRepository.findById(note.projectId)?.workspaceId ?: throw ProjectNotFoundException(),
                ),
            )
        chat.acquireLock(userId, Instant.now(), LOCK_TTL_SECONDS)
        return chat
    }

    /** 보유자 본인일 때만 해제한다 — TTL(300초)을 넘겨 다른 유저가 재획득한 뒤라면 그 잠금을 지우지 않는다. */
    @Transactional
    fun release(chatId: String, userId: String) {
        val chat = noteSharedChatRepository.findById(chatId) ?: return
        if (chat.lockedByUserId == userId) chat.releaseLock()
    }

    companion object {
        const val LOCK_TTL_SECONDS = 300L
    }
}
