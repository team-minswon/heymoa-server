package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
import com.heymoa.agentchat.domain.NoteSharedChat
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.application.exception.ProjectNotFoundException
import com.heymoa.user.application.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/**
 * 공유 챗봇 히스토리 + 잠금 상태 조회(노트 멤버 전원). 계약상 chatId가 required라 챗이 없으면
 * 조회 시점에 멱등 생성한다.
 */
@Service
class GetNoteSharedChatMessagesService(
    private val noteAccessHandler: NoteAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val noteSharedChatQueryDao: NoteSharedChatQueryDao,
    private val projectRepository: ProjectRepository,
    private val userRepository: UserRepository,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): NoteSharedChatResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val chat = noteSharedChatRepository.findByNoteId(noteId) ?: createChat(userId, noteId)
        val chatId = requireNotNull(chat.id)
        val lockedBy = chat.lockedByUserId.takeIf { chat.isLockedAt(Instant.now()) }

        return NoteSharedChatResult(
            chatId = chatId,
            locked = lockedBy != null,
            lockedBy = lockedBy?.let { userRepository.findById(it)?.name },
            messages = noteSharedChatQueryDao.findMessagesByChatId(chatId).map(NoteSharedChatMessageResult::from),
        )
    }

    /**
     * 생성 경로에서만 노트 행 락으로 동시 생성을 직렬화한다(note_id unique 제약 위반 방지).
     * 잠금 획득 경로(NoteSharedChatLockHandler)도 같은 행 락을 쓰므로 두 생성자가 서로 직렬화된다.
     * 폴링이 대부분인 조회 경로에서 락을 매번 잡지 않도록 챗이 없을 때만 탄다.
     */
    private fun createChat(userId: String, noteId: String): NoteSharedChat {
        val note = noteAccessHandler.requireNoteMemberForUpdate(userId, noteId)
        return noteSharedChatRepository.findByNoteId(noteId)
            ?: noteSharedChatRepository.save(
                NoteSharedChat.create(
                    noteId,
                    projectRepository.findById(note.projectId)?.workspaceId ?: throw ProjectNotFoundException(),
                ),
            )
    }
}
