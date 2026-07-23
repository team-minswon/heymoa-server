package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.ai.AgentChatApprovalClient
import com.heymoa.note.application.NoteAccessHandler
import org.springframework.stereotype.Component
import java.time.Clock

/**
 * 승인 응답 조율: 존재·상태(404) → 입력자(403) → **재개 직전 현재 멤버십 재검증** → AI 재개 중계.
 * 승인은 스트림 밖 별도 HTTP 요청이라 승인 요청 생성 시점의 권한만 믿으면 그 사이 워크스페이스에서
 * 제외된 유저가 쓰기 도구를 승인할 수 있다(contracts/agent-chat-flow.md 승인 경계).
 */
@Component
class ToolApprovalResolutionHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val noteSharedChatRepository: NoteSharedChatRepository,
    private val noteAccessHandler: NoteAccessHandler,
    private val agentChatApprovalClient: AgentChatApprovalClient,
    private val clock: Clock,
) {
    fun resolve(userId: String, chatId: String, approvalId: String, decision: String) {
        val approval = toolApprovalRepository.findById(approvalId)
        // 404 판정이 403보다 먼저다 — 존재하지 않는 approval에 403을 주면 존재가 새어 나간다.
        // 대기 상한(300초)을 넘긴 PENDING도 없는 것으로 본다 — 프로세스가 죽어 잔존한 row는
        // status만 보면 영원히 승인 가능해 보인다(재개할 스트림·interrupt가 이미 없다).
        val staleBefore = clock.instant().minus(ToolApproval.WAIT_TIMEOUT)
        if (approval == null ||
            approval.chatId != chatId ||
            approval.status != ToolApprovalStatus.PENDING ||
            !approval.createdAt.isAfter(staleBefore)
        ) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
        if (approval.requestedByUserId != userId) {
            throw NotApprovalOwnerException("승인 입력자가 아닙니다: chatId=$chatId, approvalId=$approvalId")
        }
        requireCurrentAccess(userId, chatId)

        if (!agentChatApprovalClient.resolve(chatId, approvalId, decision)) {
            // 404만 돌려주고 row는 PENDING으로 둔다. AI 404는 "만료"일 수도, "먼저 온 중복 요청이
            // 이미 interrupt를 소비함"일 수도 있고 서버는 둘을 구분할 수 없다 — 여기서 EXPIRED로
            // 만들면 더블 클릭의 두 번째 요청이 진행 중인 확정(resolved tee)을 죽여 승인 이력과
            // TOOL 메시지가 사라진다. 만료 판정은 시간(WAIT_TIMEOUT)과 정리 스케줄러가 한다.
            throw ApprovalNotFoundException("heymoa-ai에 승인 대기가 없습니다: $approvalId")
        }
    }

    /**
     * chatId 하나로 개인·공유 두 종류를 구분한다 — 공유 챗 테이블에 있으면 노트 멤버십과 회의 ACTIVE를,
     * 아니면 개인 챗의 소유권 + scope별 현재 멤버십을 확인한다(둘 다 아니면 개인 챗 404).
     *
     * 공유 챗의 ACTIVE 재검증은 입력 경로(relay)와 게이트를 맞추기 위한 것이다. 승인은 스트림 밖
     * 별도 요청이라 그 사이 회의가 끝날 수 있는데, 여기서 막지 않으면 도구는 실행되고 tee만
     * appendToolWhileMeetingActive에서 실패해 외부 변경 기록이 히스토리에 남지 않는다.
     */
    private fun requireCurrentAccess(userId: String, chatId: String) {
        val sharedChat = noteSharedChatRepository.findById(chatId)
        if (sharedChat != null) {
            val note = noteAccessHandler.requireNoteMember(userId, sharedChat.noteId)
            if (!note.isMeetingActive()) throw MeetingNotActiveException("회의가 진행 중이 아닙니다.")
            return
        }
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
    }
}
