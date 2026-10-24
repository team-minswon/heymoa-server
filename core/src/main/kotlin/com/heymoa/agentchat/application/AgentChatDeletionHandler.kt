package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.AgentChat
import com.heymoa.outbox.application.OutboxEventRepository
import com.heymoa.outbox.domain.OutboxEvent
import com.heymoa.shared.application.AgentChatPurgePort
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.AiDeletionOutboxEvent
import com.heymoa.shared.domain.UserEventHint
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * **에이전트 대화를 지우는 길은 이것 하나다(APP-1409·1415).** 직접 삭제([DeleteAgentChatService]), 노트 삭제
 * ([AgentChatNoteDeletionCleanup]), 프로젝트 삭제, 나가기·추방·탈퇴 중 나가기([DeleteAgentChatsOnMembershipEnded]), 워크스페이스 삭제의 마지막
 * 걸음과 탈퇴 정리([AgentChatPurgePort])가 모두 여기를 지난다. 무엇을 고르는지는 [AgentChatDeletionTarget] 이 정한다.
 *
 * 부르는 쪽 트랜잭션에서 대화 행을 id 순으로 `FOR UPDATE` 로 잠가 읽고 지운다. 메시지·턴·승인·승인 실행 기록은 FK CASCADE 로
 * 함께 사라지고, ai 의 체크포인트는 같은 트랜잭션의 `CHAT_DELETED` 아웃박스가 지운다(ai 소비는 멱등). 대화 행에 자식을 쓰는 길(턴
 * 생성·정산·승인 claim·되돌리기)은 모두 대화 행을 `FOR KEY SHARE` 로 먼저 잡으므로, 삭제 뒤에 줄 선 쪽은 「대화 없음」을 받고
 * 아무것도 쓰지 않는다.
 *
 * 지우는 것은 개인 대화뿐이다. 대화에서 승인해 만든 팀 기록(할 일·검토·지식, 외부 도구로 보낸 것)은 대화 행을 가리키지 않아 남고,
 * 누가 바꿨는지는 그 기록이 사용자 id 로 갖는다.
 *
 * 도는 턴이 있으면 커밋 뒤에 취소 키를 건다. ai 의 펜스가 다음 체크포인트 쓰기에서 막지만, 그 전에 모델 호출을 멈춰 자리를 돌려준다.
 */
@Component
class AgentChatDeletionHandler(
    private val agentChatRepository: AgentChatRepository,
    private val turnRepository: AgentChatTurnRepository,
    private val outbox: OutboxEventRepository,
    private val streamWriter: AgentChatStreamWritePort,
    private val hints: UserEventHints,
    private val clock: Clock,
) : AgentChatPurgePort {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 지운 대화를 돌려준다. 고를 것이 없으면(이미 지웠으면) 빈 목록이고 아무것도 쓰지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun delete(target: AgentChatDeletionTarget): List<AgentChat> {
        val chats = agentChatRepository.lockForDeletion(target)
        if (chats.isEmpty()) return chats
        val chatIds = chats.map { requireNotNull(it.id) }
        val liveTurnIds = turnRepository.findAllLiveByChatIds(chatIds).map { requireNotNull(it.id) }
        agentChatRepository.deleteAll(chatIds)
        val now = clock.instant()
        chatIds.forEach { chatId ->
            outbox.save(
                OutboxEvent.of(
                    eventType = AiDeletionOutboxEvent.CHAT_DELETED.name,
                    aggregateId = chatId,
                    payload = mapOf("chatId" to chatId, "deletedAt" to now.toString()),
                    now = now,
                ),
            )
        }
        chats.map { it.userId to it.workspaceId }.distinct().forEach { (userId, workspaceId) ->
            hints.publishAfterCommit(UserEventHint.ChatsChanged(userId, workspaceId))
        }
        afterCommit { liveTurnIds.forEach(::cancel) }
        return chats
    }

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllInWorkspace(workspaceId: String): Int =
        delete(AgentChatDeletionTarget.AllIn(workspaceId)).size

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllOfUser(userId: String): Int = delete(AgentChatDeletionTarget.AllOf(userId)).size

    @Transactional(propagation = Propagation.MANDATORY)
    override fun deleteAllAboutProject(projectId: String, workspaceId: String): Int =
        delete(AgentChatDeletionTarget.OnlyAboutProject(projectId, workspaceId)).size

    private fun cancel(turnId: String) {
        runCatching { streamWriter.markCancelled(turnId) }.onFailure {
            log.warn("취소 키 설정 실패: turnId={}, reason=chat_deleted, exception={}", turnId, it.javaClass.simpleName)
        }
    }
}
