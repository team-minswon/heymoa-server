package com.heymoa.agentchat.domain

import java.time.Instant

/**
 * id는 AI(에이전트 서버)가 발급하는 approvalId다. 승인 API path와 히스토리 응답에 노출되는
 * 공개 식별자이고, 발급 주체가 AI라 서버가 채번하지 않는다 — 그래서 저장 전에도 [id] 가 있다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `ToolApprovalEntity` 가 한다(APP-999). 감사 시각은 저장 전에는
 * [Instant.EPOCH] 입니다. 상태는 [resolve] 말고도 `claimForResolution`·`releaseClaim` 의 조건부 UPDATE 가 바꾸고,
 * [requestHash] 는 `bindRequest` 의 조건부 UPDATE 만 씁니다.
 */
class ToolApproval private constructor(
    val id: String,
    val chatId: String,
    /**
     * 이 승인이 되돌아갈 자리. 승인은 대화가 아니라 실행에 속한다 — 대화에만 매달면
     * 중지된 턴의 고아 카드가 남의 턴을 재개시킨다.
     *
     * nullable 인 것은 `V33` 전에 만들어진 행 때문이고 백필하지 않는다. 비어 있는 행은
     * 되돌아갈 자리를 모르는 카드라 승인 게이트가 404 로 접는다.
     */
    val turnId: String?,
    val requestedByUserId: String,
    val tool: String,
    val summary: String?,
    /**
     * 승인 카드가 「무엇을 승인하나」를 말하는 값. 서버는 해석하지 않는다 — 받아서 저장하고
     * 그대로 돌려준다. 안에 무엇이 들었든 화면에서는 글자다.
     *
     * 프레임이 아니라 행에 있는 이유는 재진입이다 — 카드를 띄운 채 나갔다 돌아오면 인자를
     * 나른 `tool_call_start` 는 이미 버퍼에서 밀려났다.
     *
     * 인자 없는 도구와 옛 행은 비어 있고, 그때 카드는 요약만으로 묻는다.
     */
    val args: String?,
    /** 사람이 읽는 카드 내용([ApprovalCard]). ai 가 안 보냈거나 모양이 계약 밖이었거나 옛 행이면 비어 있다. */
    val card: ApprovalCard?,
    status: ToolApprovalStatus,
    /**
     * 사람이 고른 답입니다. claim 때 같이 씁니다 — 확정은 정산이 하므로 그 전의 `RESOLVING` 에서도
     * 무엇을 골랐는지 알 수 있습니다. claim 전과 옛 행은 비어 있습니다. 저장소의 조건부 UPDATE 만 쓰므로 모델은 읽기만 합니다.
     */
    val decision: ToolApprovalDecision?,
    /**
     * 이 승인으로 처음 실행된 쓰기 요청의 지문([REQUEST_HASH_ALGORITHM] 16진수, [REQUEST_HASH_LENGTH]자)입니다. 승인 하나는
     * 요청 하나만 허락하므로, 같은 승인으로 오는 다른 요청은 쓰기 가드가 거절합니다. 아직 실행된 쓰기가 없으면 비어 있습니다.
     * 저장소의 조건부 UPDATE(`bindRequest`)만 쓰므로 모델은 읽기만 합니다.
     */
    val requestHash: String?,
    resolvedAt: Instant?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    var status: ToolApprovalStatus = status
        private set

    var resolvedAt: Instant? = resolvedAt
        private set

    init {
        require(tool.isNotBlank() && tool.length <= 100) { "도구 이름은 1~100자여야 합니다." }
    }

    /** 사람이 답을 끝낸 승인. `RESOLVING` 은 재개가 도는 중이라 아직 아니다. */
    val isResolved: Boolean
        get() = status == ToolApprovalStatus.APPROVED || status == ToolApprovalStatus.REJECTED

    /** 승인이 쓰기를 허락하는가입니다. 재개 중(`RESOLVING`)이면 저장된 decision 이 승인일 때, 확정됐으면 `APPROVED` 일 때입니다. */
    val approvedForWrite: Boolean
        get() = status == ToolApprovalStatus.APPROVED ||
            (status == ToolApprovalStatus.RESOLVING && decision == ToolApprovalDecision.APPROVED)

    /**
     * 확정한다. `PENDING`·`RESOLVING` 에서만 간다 — 이미 확정됐으면 재수신이므로 호출자가 걸러낸다.
     */
    fun resolve(decision: ToolApprovalStatus, now: Instant) {
        val isValidDecision = decision == ToolApprovalStatus.APPROVED || decision == ToolApprovalStatus.REJECTED
        check(!isResolved && isValidDecision) {
            "PENDING·RESOLVING 상태에서만 APPROVED/REJECTED로 확정할 수 있습니다."
        }
        status = decision
        resolvedAt = now
    }

    companion object {
        /** 쓰기 요청 지문의 다이제스트 알고리즘입니다. 바꾸면 [REQUEST_HASH_LENGTH] 와 `request_hash` 열 길이도 같이 바꿉니다. */
        const val REQUEST_HASH_ALGORITHM = "SHA-256"

        /** [REQUEST_HASH_ALGORITHM] 다이제스트(32바이트)의 16진수 길이이자 `request_hash` 열 길이입니다. */
        const val REQUEST_HASH_LENGTH = 64

        fun create(
            approvalId: String,
            chatId: String,
            turnId: String?,
            requestedByUserId: String,
            tool: String,
            summary: String?,
            args: String?,
            card: ApprovalCard? = null,
        ): ToolApproval = ToolApproval(
            approvalId,
            chatId,
            turnId,
            requestedByUserId,
            tool,
            summary,
            args,
            card,
            ToolApprovalStatus.PENDING,
            null,
            null,
            null,
            Instant.EPOCH,
            Instant.EPOCH,
        )

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            chatId: String,
            turnId: String?,
            requestedByUserId: String,
            tool: String,
            summary: String?,
            args: String?,
            status: ToolApprovalStatus,
            decision: ToolApprovalDecision?,
            requestHash: String?,
            resolvedAt: Instant?,
            createdAt: Instant,
            updatedAt: Instant,
            card: ApprovalCard? = null,
        ): ToolApproval = ToolApproval(
            id,
            chatId,
            turnId,
            requestedByUserId,
            tool,
            summary,
            args,
            card,
            status,
            decision,
            requestHash,
            resolvedAt,
            createdAt,
            updatedAt,
        )
    }
}
