package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.NoteSharedChatMessageResult
import com.heymoa.agentchat.application.dto.NoteSharedChatResult
import com.heymoa.agentchat.application.dto.PendingToolApprovalResult
import com.heymoa.note.application.NoteAccessHandler
import com.heymoa.user.application.UserNameHandler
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
    private val noteSharedChatQueryDao: NoteSharedChatQueryDao,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val userNameHandler: UserNameHandler,
) {
    @Transactional
    operator fun invoke(userId: String, noteId: String): NoteSharedChatResult {
        noteAccessHandler.requireNoteMember(userId, noteId)
        val chat = noteSharedChatLockHandler.findOrCreateFor(userId, noteId)
        val chatId = requireNotNull(chat.id)
        val lockedBy = chat.lockedByUserId.takeIf { chat.isLockedAt(Instant.now()) }
        // 계약상 단건 노출 — 정상 흐름에선 PENDING이 동시에 1건이지만, 방어적으로 최신 1건을 고른다.
        // createdAt 동률 시에도 결정적으로 고르도록 id를 보조 정렬로 쓴다(표시 전용이지만 폴링 간 흔들림 방지).
        val pendingApproval = toolApprovalRepository.findAllPendingByChatId(chatId)
            .maxWithOrNull(compareBy({ it.createdAt }, { it.id }))

        return NoteSharedChatResult(
            chatId = chatId,
            locked = lockedBy != null,
            lockedBy = lockedBy?.let(userNameHandler::findName),
            pendingApproval = pendingApproval?.let(PendingToolApprovalResult::from),
            messages = noteSharedChatQueryDao.findMessagesByChatId(chatId).map(NoteSharedChatMessageResult::from),
        )
    }
}
