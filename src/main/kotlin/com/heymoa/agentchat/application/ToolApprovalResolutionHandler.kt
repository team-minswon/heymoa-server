package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.exception.ApprovalNotFoundException
import com.heymoa.agentchat.application.exception.NotApprovalOwnerException
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.ai.AgentChatApprovalClient
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 승인 응답 조율: [존재·상태(404) → 입력자(403) → **재개 직전 현재 멤버십 재검증** → 원자적
 * claim]을 한 트랜잭션으로 묶고([validateAndClaim]), AI 재개 중계는 그 밖에서 한다([relayDecision]).
 * 승인은 스트림 밖 별도 HTTP 요청이라 승인 요청 생성 시점의 권한만 믿으면 그 사이 워크스페이스에서
 * 제외된 유저가 쓰기 도구를 승인할 수 있다.
 */
@Component
class ToolApprovalResolutionHandler(
    private val toolApprovalRepository: ToolApprovalRepository,
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val agentChatApprovalClient: AgentChatApprovalClient,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 검증과 claim을 **한 트랜잭션** 안에서 끝낸다.
     *
     * 공유 회의 챗봇이 사라지면서 **회의 게이트가 통째로 없어졌다.** 예전에는 노트 행 락으로
     * 회의 종료와 직렬화해야 했는데, 이제 대화가 회의록에 안 매달리므로 지킬 대상이 없다 —
     * 남는 것은 워크스페이스 멤버십 하나이고 그것은 락 없이 읽어도 된다.
     */
    @Transactional
    fun validateAndClaim(userId: String, chatId: String, approvalId: String) {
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

        // 위 검사는 읽은 스냅샷이다. 아무 락도 이 row를 지켜 주지 않으므로 검사 직후 relay의
        // finally나 watchdog이 EXPIRED로 바꿀 수 있고, 멤버십 확인이 도는 사이 상한 자체를 넘길
        // 수도 있다. 그래서 상태와 상한을 같은 조건부 UPDATE로 다시 걸어 claim하고, 성공분만
        // 호출한다. 더블 클릭도 같은 지점에서 배제된다.
        if (!toolApprovalRepository.claimForResolution(approvalId, clock.instant().minus(ToolApproval.WAIT_TIMEOUT))) {
            throw ApprovalNotFoundException("승인 요청이 없거나 이미 처리됐습니다: $approvalId")
        }
    }

    /**
     * claim에 성공한 요청만 호출한다. 외부 HTTP라 claim 트랜잭션 **밖**이어야 한다.
     *
     * 실패해도 claim을 PENDING으로 되돌리지 않는다. 5xx·read timeout·연결 끊김은 "AI가 처리했는지"를
     * 서버가 알 수 없는 결과다 — 되돌리면 승인 카드가 다시 뜨고 두 번째 승인이 통과해 같은 **쓰기**
     * 도구가 두 번 실행될 수 있다. 되돌리지 않으면 그 승인은 상한(300초)까지 막히고 watchdog이 치운다.
     * 외부 부작용의 중복 실행이 승인 한 건을 잃는 것보다 비싸므로 후자를 택한다(AI 측 interrupt도
     * 같은 상한에 만료되므로 상태가 갈리지 않는다).
     */
    fun relayDecision(chatId: String, approvalId: String, decision: String) {
        val resumed = agentChatApprovalClient.resolve(chatId, approvalId, decision)
        // 호출 **뒤**에 남긴다. 앞에 남기면 프로세스가 죽었을 때 "중계했다"만 있고 결과가 없어
        // 재구성이 더 애매해지고, 왕복 자체는 OutboundHttpLoggingInterceptor가 이미 2줄 남긴다.
        log.info(
            "도구 승인 재개 중계: chatId={}, approvalId={}, decision={}, resumed={}",
            chatId,
            approvalId,
            decision,
            resumed,
        )
        if (!resumed) {
            // 404만 돌려주고 row는 RESOLVING으로 둔다(PENDING 복구 금지). AI 404는 "만료"일 수도,
            // "이 승인이 이미 소비됨"일 수도 있고 서버는 둘을 구분할 수 없다 — PENDING으로 되돌리면
            // 재개 불가한 승인을 다시 누를 수 있게 되고, EXPIRED로 만들면 뒤늦게 도착한 resolved tee가
            // 살아 있는 확정을 잃는다. 만료 판정은 시간(WAIT_TIMEOUT)과 watchdog이 한다.
            throw ApprovalNotFoundException("heymoa-ai에 승인 대기가 없습니다: $approvalId")
        }
    }

    /**
     * 대화가 하나뿐이라 갈래도 하나다 — 소유권 + 현재 워크스페이스 멤버십.
     *
     * **승인 요청 시점의 권한을 안 믿는다.** 승인은 스트림 밖 별도 요청이라 그 사이에 유저가
     * 워크스페이스에서 빠질 수 있고, 그러면 남의 워크스페이스에 쓰기 도구를 실행시키게 된다.
     */
    private fun requireCurrentAccess(userId: String, chatId: String) {
        agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
    }
}
