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
 * 승인 응답 조율: 존재·상태(404) → 입력자(403) → **재개 직전 현재 멤버십 재검증** → 원자적 claim →
 * AI 재개 중계.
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

        // 위 검사는 읽은 스냅샷이라, 검사와 AI 호출 사이에 relay의 finally나 watchdog이 같은 row를
        // EXPIRED로 바꿔도 호출은 그대로 나간다(도구는 실행되는데 스트림이 이미 끝나 이력이 유실).
        // 그래서 AI 호출 직전에 PENDING→RESOLVING을 조건부 UPDATE로 claim하고, 성공한 요청만 호출한다.
        // 더블 클릭도 같은 지점에서 배제된다 — 둘 중 하나만 claim에 성공한다.
        if (!toolApprovalRepository.claimForResolution(approvalId)) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }

        // 중계가 던지는 실패(5xx·네트워크)는 AI에 대기가 그대로 남아 있을 수 있다 — claim을 되돌려
        // 재시도를 허용한다. 여기서 안 풀면 일시적 장애 한 번에 watchdog 상한(300초)까지 승인이 막힌다.
        val resumed = runCatching { agentChatApprovalClient.resolve(chatId, approvalId, decision) }
            .onFailure { toolApprovalRepository.releaseClaim(approvalId) }
            .getOrThrow()
        if (!resumed) {
            // 404만 돌려주고 row는 RESOLVING으로 둔다(PENDING 복구 금지). AI 404는 "만료"일 수도,
            // "이 승인이 이미 소비됨"일 수도 있고 서버는 둘을 구분할 수 없다 — PENDING으로 되돌리면
            // 재개 불가한 승인을 다시 누를 수 있게 되고, EXPIRED로 만들면 뒤늦게 도착한 resolved tee가
            // 살아 있는 확정을 잃는다. 만료 판정은 시간(WAIT_TIMEOUT)과 watchdog이 한다.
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
