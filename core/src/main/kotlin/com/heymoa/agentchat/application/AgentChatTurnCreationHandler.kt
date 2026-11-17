package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.AgentChatNotFoundException
import com.heymoa.agentchat.application.exception.AgentChatTurnInProgressException
import com.heymoa.agentchat.domain.AgentChatMessage
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.NoteState
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.analysis.application.ReadMeetingAnalysisFlowHandler
import com.heymoa.note.application.NoteRepository
import com.heymoa.note.application.NoteWriteHandler
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.user.application.UserDao
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Component
class AgentChatTurnCreationHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val noteRepository: NoteRepository,
    private val noteWriter: NoteWriteHandler,
    private val readMeetingAnalysisFlowHandler: ReadMeetingAnalysisFlowHandler,
    private val clock: Clock,
    private val hints: UserEventHints,
    private val titleRequests: RequestAgentChatTitleHandler,
    private val users: UserDao,
) {
    @Transactional
    fun create(userId: String, chatId: String, message: String, scope: List<ScopeRef>): String {
        noteWriter.lockAllForShare(scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.sorted())
        if (!agentChatRepository.lockForKeyShare(chatId)) throw AgentChatNotFoundException()
        val chat = agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

        // DB 제약 예외로 받으면 Postgres 트랜잭션이 abort 돼 그 자리에서 어느 턴이 도는지 못 물어서 먼저 거릅니다
        turnRepository.findLiveByChatId(chatId)?.let { throw AgentChatTurnInProgressException(it.id) }

        if (chat.language == null) {
            agentChatRepository.initializeLanguage(chatId, users.findCurrentUserInfo(userId)?.language ?: Language.KO)
        }

        val turn = turnRepository.save(AgentChatTurn.start(chatId))
        val turnId = requireNotNull(turn.id)
        messageRepository.save(AgentChatMessage.createUser(chatId, turnId, message, scope, noteStatesOf(scope)))
        if (chat.titleFromFirstQuestion(message)) {
            agentChatRepository.replaceTitle(chatId, chat.title, chat.titleSource, listOf(AgentChatTitleSource.DEFAULT))
        }
        val now = clock.instant()
        agentChatRepository.touch(chatId, now)
        titleRequests.requestOnce(chatId, turnId, message, chat.workspaceId, now)
        hints.publishAfterCommit(UserEventHint.ChatsChanged(chat.userId, chat.workspaceId))

        return turnId
    }

    private fun noteStatesOf(scope: List<ScopeRef>): List<NoteState> =
        scope.filter { it.kind == ScopeRefKind.NOTE }.mapNotNull { ref ->
            noteRepository.findById(ref.id)?.let {
                NoteState(requireNotNull(it.id), it.meetingStatus, readMeetingAnalysisFlowHandler(ref.id))
            }
        }

    @Transactional
    fun discard(turnId: String) {
        val chatId = turnRepository.findById(turnId)?.chatId ?: return
        if (!agentChatRepository.lockForKeyShare(chatId)) return
        val turn = turnRepository.findByIdForUpdate(turnId)
        if (turn?.status != AgentChatTurnStatus.IN_PROGRESS) return
        messageRepository.deleteByTurnId(turnId)
        turnRepository.delete(turnId)
        agentChatRepository.findById(turn.chatId)?.let {
            hints.publishAfterCommit(UserEventHint.ChatsChanged(it.userId, it.workspaceId))
        }
    }
}
