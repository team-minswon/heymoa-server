package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
import com.heymoa.note.application.NoteAccessHandler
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
    private val noteSharedChatLockHandler: NoteSharedChatLockHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val noteSharedChatQueryDao: NoteSharedChatQueryDao,
    private val userRepository: UserRepository,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): NoteSharedChatResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        // 폴링이 대부분인 정상 경로(챗 존재)에서는 노트 행 락을 잡지 않고, 생성이 필요할 때만 락을 잡아
        // 잠금 획득 경로(NoteSharedChatLockHandler.acquire)와 서로 직렬화한다.
        val chat = noteSharedChatRepository.findByNoteId(noteId)
            ?: noteSharedChatLockHandler.findOrCreate(noteAccessHandler.requireNoteMemberForUpdate(userId, noteId))
        val chatId = requireNotNull(chat.id)
        val lockedBy = chat.lockedByUserId.takeIf { chat.isLockedAt(Instant.now()) }

        return NoteSharedChatResult(
            chatId = chatId,
            locked = lockedBy != null,
            lockedBy = lockedBy?.let { userRepository.findById(it)?.name },
            messages = noteSharedChatQueryDao.findMessagesByChatId(chatId).map(NoteSharedChatMessageResult::from),
        )
    }
}
