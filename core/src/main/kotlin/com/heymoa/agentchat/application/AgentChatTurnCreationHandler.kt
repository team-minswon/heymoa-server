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
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.Language
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.user.application.UserDao
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 턴 행 · 질문 행 · 제목이 한 트랜잭션으로 들어간다. 셋 중 하나만 남으면 화면이 답할 수
 * 없는 상태가 된다 — 질문 없는 턴은 무엇을 재시도할지 모르고, 턴 없는 질문은 영원히 답이 없다.
 *
 * [StartAgentChatTurnHandler]와 갈라 둔 이유가 여기 있다. 유니크 위반은 이 트랜잭션을
 * rollback-only로 만들므로, 잡아서 409로 바꾸는 일은 밖에서 해야 한다.
 */
@Component
class AgentChatTurnCreationHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val messageRepository: AgentChatMessageRepository,
    private val noteRepository: NoteRepository,
    private val readMeetingAnalysisFlowHandler: ReadMeetingAnalysisFlowHandler,
    private val clock: Clock,
    private val hints: UserEventHints,
    private val titleRequests: RequestAgentChatTitleHandler,
    private val users: UserDao,
) {
    /**
     * 소유권을 한 번 더 본다. 스트림을 열기 전 검증이 이미 봤지만, 여기서 안 보면 이 핸들러는
     * 「불러 준 `chatId`를 믿는」 모양이 된다 — 다음 호출자가 검증을 빠뜨리면 조용히 열린다.
     * 인덱스 조회 하나 값이다.
     */
    @Transactional
    fun create(userId: String, chatId: String, message: String, scope: List<ScopeRef>): String {
        // 삭제와 겹치는 쓰기 규칙이다(APP-1409). 범위 노트(`FOR SHARE`) → 대화(`FOR KEY SHARE`) 순서로 잡는다. 노트 삭제(프로젝트 →
        // 노트 → 대화)가 이 질문을 보고 「노트에 딸린 대화」를 판정하고, 대화 삭제 뒤에 줄 선 질문은 404 로 끝난다(FK 위반 500 이 아니라).
        // 범위 검증은 앞에서 끝났다. 그 사이 지워진 노트는 잠글 것이 없을 뿐이고, 죽은 id 는 조회 때 재검증이 다룬다.
        noteRepository.lockAllForShare(scope.filter { it.kind == ScopeRefKind.NOTE }.map { it.id }.sorted())
        if (!agentChatRepository.lockForKeyShare(chatId)) throw AgentChatNotFoundException()
        val chat = agentChatRepository.findByIdAndUserId(chatId, userId) ?: throw AgentChatNotFoundException()

        // 흔한 쪽을 여기서 거른다 — 답이 도는 중에 또 보낸 경우다. DB 제약을 예외로 받으면
        // 트랜잭션이 죽어서 「어느 턴이 도나」를 그 자리에서 못 물어본다.
        turnRepository.findLiveByChatId(chatId)?.let { throw AgentChatTurnInProgressException(it.id) }

        if (chat.language == null) {
            agentChatRepository.initializeLanguage(chatId, users.findCurrentUserInfo(userId)?.language ?: Language.KO)
        }

        val turn = turnRepository.save(AgentChatTurn.start(chatId))
        val turnId = requireNotNull(turn.id)
        messageRepository.save(AgentChatMessage.createUser(chatId, turnId, message, scope, noteStatesOf(scope)))
        // 조건부 UPDATE 다 — 그 사이 사용자가 이름을 바꿨으면 덮지 않는다(APP-1431).
        if (chat.titleFromFirstQuestion(message)) {
            agentChatRepository.replaceTitle(chatId, chat.title, chat.titleSource, listOf(AgentChatTitleSource.DEFAULT))
        }
        // 목록 정렬이 참이 되는 자리다. 메시지도 턴도 다른 표라 대화 행을 건드리는 것이
        // 없으면 정렬이 조용히 생성 역순이 되고, 그 거짓이 화면상 멀쩡하다.
        val now = clock.instant()
        agentChatRepository.touch(chatId, now)
        // 본문이 있는 첫 질문이면 AI 제목을 한 번 요청한다 — 답과 나란히 짓게(APP-1443). 두 번째부터는 표식이 막는다
        titleRequests.requestOnce(chatId, turnId, message, chat.workspaceId, now)
        // 도는 턴이 생겼다 — 목록의 진행 표시가 바뀐다
        hints.publishAfterCommit(UserEventHint.ChatsChanged(chat.userId, chat.workspaceId))

        return turnId
    }

    /**
     * 범위 노트의 지금 상태를 찍습니다. 재개 때 다시 판정하지 않으려고 USER 행에 굳힙니다 — 승인을 기다리는 동안 바뀐 상태는
     * 쓰기 서비스의 거절로 드러납니다.
     */
    private fun noteStatesOf(scope: List<ScopeRef>): List<NoteState> =
        scope.filter { it.kind == ScopeRefKind.NOTE }.mapNotNull { ref ->
            noteRepository.findById(ref.id)?.let {
                NoteState(requireNotNull(it.id), it.meetingStatus, readMeetingAnalysisFlowHandler(ref.id))
            }
        }

    /**
     * 질문 행이 먼저다. 턴을 먼저 지우면 외래키가 질문의 `turn_id` 를 비워 「턴 없는 질문」이 남는다.
     * 그 사이 중지 · 워치독이 굳혔으면 그 기록이 참이라 안 지운다 — 행을 잠그고 본다.
     */
    @Transactional
    fun discard(turnId: String) {
        // 대화 → 턴 순서다. 대화 삭제의 CASCADE 와 순서가 엇갈리면 서로 물린다(APP-1409).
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
