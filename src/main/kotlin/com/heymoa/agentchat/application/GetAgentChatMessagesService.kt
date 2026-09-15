package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.PendingApproval
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
    private val scopeRefResolver: ScopeRefResolver,
    private val reader: AgentChatStreamReader,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val payloads: AgentChatEventPayloads,
    private val userNameHandler: UserNameHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **범위를 읽을 때 다시 확인한다.** 대화가 회의록을 참조하지 않게 되면서 노트 삭제가
     * 채팅에 안 닿는다 — JSONB 에 죽은 id 가 남고, 그것을 화면이 못 그리게 여기서 제목을 지운다.
     *
     * 재검증은 **대화 하나에 쿼리 한 벌**이다. 행마다 부르면 메시지 수만큼 왕복이 난다.
     *
     * ★ **소유권이 아니라 현재 멤버십을 본다.** 재검증이 노트·프로젝트의 **지금 제목**을 다시
     * 당기므로, 소유권만 보면 워크스페이스에서 제거된 사람이 자기 옛 대화를 통해 그 뒤의 제목
     * 변경까지 계속 읽는다. 중계(`requireOwnedChatWithScope`)가 이미 같은 검사를 하고 있었고,
     * 여기만 빠져 있었다.
     */
    @Transactional(readOnly = true)
    operator fun invoke(userId: String, chatId: String): AgentChatHistoryResult {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val messages = agentChatMessageQueryDao.findByChatId(chatId)
        // ★ **한 번만 읽고 둘을 파생한다.** 두 번 읽으면 READ_COMMITTED 에서 서로 다른
        // 스냅샷을 봐서, 그 사이 새 턴이 시작되면 `activeTurn=null` 인데
        // `lastTurn=IN_PROGRESS` 같은 **자기모순 응답**이 나간다.
        //
        // 「도는 턴」은 마지막 턴이 안 끝났을 때뿐이다 — `uq_agent_chat_turns_live` 가 대화당
        // 도는 턴을 하나로 묶어 두므로, 도는 턴이 있으면 그것이 곧 마지막 턴이다.
        val lastTurn = turnRepository.findLatestByChatId(chatId)
        val activeTurn = lastTurn?.takeUnless { it.status.terminal }
        val live = activeTurn?.let { liveOf(chatId, chat.userId, it) } ?: Live.NONE
        // USER 행은 `scope`, ASSISTANT 행은 `refs` 를 든다. 밖에서는 같은 필드 하나로 보인다.
        //
        // **굳은 행과 재구성한 행을 한 번에 푼다.** 재검증은 대화 하나에 쿼리 한 벌이어야 한다 —
        // 두 벌로 나누면 도는 턴이 있을 때마다 왕복이 배가 된다.
        val resolved = scopeRefResolver.resolveAll(
            chat.workspaceId,
            messages.map { it.scope ?: it.refs } + live.rows.map { it.scope },
        )
        return AgentChatHistoryResult(
            messages = messages.mapIndexed { i, projection -> AgentChatMessageResult.from(projection, resolved[i]) } +
                live.rows.mapIndexed { i, row -> row.copy(scope = resolved[messages.size + i].orEmpty()) },
            activeTurn = activeTurn,
            lastTurn = lastTurn,
            cursor = live.cursor,
            // **승인 대기일 때만 카드를 싣는다.** 만료를 안 두므로 중지된 옛 턴의 `PENDING`
            // 행이 저절로 사라지지 않고, 상태로 안 가르면 그것이 새 턴 위에 「눌러도 404 인
            // 카드」로 뜬다.
            pendingApproval = activeTurn
                ?.takeIf { it.status == AgentChatTurnStatus.WAITING_APPROVAL }
                ?.let { toolApprovalRepository.findPendingByTurnId(requireNotNull(it.id)) }
                ?.let { PendingApproval(it.id, it.tool, it.summary, it.args) },
        )
    }

    /** 재구성한 행과 그 뒤를 가리키는 커서. **둘은 한 몸이다** — 따로 움직이면 한쪽이 비거나 두 벌이 된다. */
    private data class Live(val rows: List<AgentChatMessageResult>, val cursor: String?) {
        companion object {
            val NONE = Live(emptyList(), null)
        }
    }

    /**
     * 도는 턴의 **아직 안 굳은 구간**을 행으로 만들고, 커서를 그 구간이 끝난 자리로 준다.
     * 밀린 것을 여기서 한 덩어리로 줘야 브라우저가 재접속마다 프레임을 하나씩 다시 안 받는다.
     *
     * `WAITING_APPROVAL` 은 **재구성하지 않는다.** 카드가 그 구간의 마지막 프레임이고 카드까지의
     * 행은 정산이 이미 넣었다 — 다시 만들면 두 벌이 된다. 커서는 그 카드다.
     *
     * Redis 예외면 행도 커서도 없다. 처음부터 재생하고 겹치면 web 이 히스토리로 접는다 —
     * 히스토리가 통째로 안 나가는 쪽이 더 나쁘다.
     */
    private fun liveOf(chatId: String, ownerId: String, turn: AgentChatTurn): Live = runCatching {
        val turnId = requireNotNull(turn.id)
        val frames = reader.readAll(turnId)
        when {
            frames.isEmpty() -> Live.NONE

            turn.status == AgentChatTurnStatus.WAITING_APPROVAL -> Live(
                emptyList(),
                frames.lastOrNull { it.name == ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST }?.id,
            )

            else -> Live(rowsOf(chatId, ownerId, turnId, frames), frames.last().id)
        }
    }.getOrElse {
        log.warn("턴 스트림을 읽지 못해 도는 턴 없이 답합니다: turnId={}, reason={}", turn.id, it.javaClass.simpleName)
        Live.NONE
    }

    /**
     * 정산이 행을 만드는 규칙과 **같은 것을 쓴다** — 구간 경계는 [TurnFrames.segmentOf], 도구 귀속은
     * [ToolApprovalEventHandler.contextOf], 답은 [TurnFrames.partialAnswerOf]. 규칙이 두 곳에 있으면
     * 어긋나고 그 어긋남은 오류를 안 낸다.
     *
     * 이름 조회는 **승인 확정 프레임이 구간에 있을 때만** 한다. 대부분의 구간에는 없다.
     */
    private fun rowsOf(
        chatId: String,
        ownerId: String,
        turnId: String,
        frames: List<StreamFrame>,
    ): List<AgentChatMessageResult> {
        val segment = TurnFrames.segmentOf(frames, AgentChatTurnStatus.IN_PROGRESS)
        val context = toolApprovalEventHandler.contextOf(frames, segment)
        val requester by lazy { userNameHandler.requireName(ownerId) }
        val rows = mutableListOf<AgentChatMessageResult>()
        segment.forEach { frame ->
            when (frame.name) {
                TurnFrames.EVENT_THINKING_DELTA -> payloads.thinkingText(frame.data)
                    ?.let { rows += row(turnId, AgentChatMessageRole.THINKING, it, frame.at) }

                in ToolApprovalEventHandler.APPROVAL_EVENTS ->
                    toolApprovalEventHandler.derive(chatId, requester, frame.name, frame.data, context) {
                            content,
                            tool,
                            decision,
                            status,
                            url,
                            refs,
                        ->
                        rows += row(
                            turnId,
                            AgentChatMessageRole.TOOL,
                            content,
                            frame.at,
                            refs.orEmpty(),
                            ToolEventResult(tool, decision, status, url),
                        )
                    }
            }
        }
        // 답은 늘 마지막이다. 아직 자라는 중이라 그 뒤에 올 것이 없다.
        TurnFrames.partialAnswerOf(segment)
            ?.let { rows += row(turnId, AgentChatMessageRole.ASSISTANT, it, frames.last().at) }
        return rows
    }

    private fun row(
        turnId: String,
        role: AgentChatMessageRole,
        content: String,
        at: java.time.Instant,
        scope: List<com.heymoa.agentchat.domain.ScopeRef> = emptyList(),
        toolEvent: ToolEventResult? = null,
    ) = AgentChatMessageResult(turnId, role, content, scope, toolEvent, at)
}
