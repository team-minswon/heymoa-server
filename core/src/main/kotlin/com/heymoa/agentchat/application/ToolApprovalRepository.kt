package com.heymoa.agentchat.application

import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalDecision

interface ToolApprovalRepository {
    /**
     * 같은 id가 없을 때만 등록한다(ON CONFLICT DO NOTHING). 새로 등록했으면 true.
     *
     * "조회로 확인하고 없으면 save"는 동시 도착 시 둘 다 검사를 통과해 PK가 충돌하고, JPA의 INSERT는
     * 커밋 시점에 나가므로 그 예외가 호출부의 runCatching 밖에서 터져 중계 스트림을 끊는다.
     * Postgres는 제약 위반이 나면 트랜잭션 전체를 abort하므로 같은 트랜잭션에서 잡아 복구할 수도 없다
     * — 멱등 판정을 DB에 맡긴다.
     *
     * 대화가 이미 지워졌으면 등록하지 않고 false다. 넣으면 아무도 안 가리키는 고아 행이 남는다.
     */
    fun insertIfAbsent(approval: ToolApproval): Boolean

    /**
     * 확정한 값(`status`·`resolvedAt`)을 저장된 행에 반영한다. 모델은 변경 감지로 저장되지 않으니 [ToolApproval.resolve] 뒤에
     * 부른다. 행은 [insertIfAbsent] 가 먼저 넣으므로 없으면 호출 순서 오류다.
     */
    fun save(approval: ToolApproval): ToolApproval

    fun findById(id: String): ToolApproval?

    /**
     * 그 턴의 답 안 한 카드. 턴으로 찾는다 — 대화로 찾으면 중지된 옛 턴의 행까지 잡힌다.
     *
     * `PENDING` 만 본다. `RESOLVING` 은 재개 중계가 도는 중이라 카드가 이미 눌린 것이고,
     * 다시 그리면 사용자가 두 번 누르게 된다.
     */
    fun findPendingByTurnId(turnId: String): ToolApproval?

    /**
     * `PENDING` 일 때만 `RESOLVING` 으로 전이(원자적 claim)하며 사람이 고른 [decision] 을 같이 씁니다.
     * 전이했으면 true — 이 요청만 재개합니다.
     *
     * 승인에는 만료가 없어서 시간 상한도 없다. 상한을 두면 지난 카드가 「거절」로 기록되고 사용자는
     * 아무것도 안 눌렀는데 거절한 것으로 남는다. 답 없는 대기를 끝내는 것은 「중지」 하나이고,
     * 중지된 턴의 카드(좀비 카드)는 시간이 아니라 `turn_id` 대조가 막는다.
     */
    fun claimForResolution(id: String, decision: ToolApprovalDecision): Boolean

    /** 재개할 자리가 없어 되돌릴 때. `RESOLVING` 일 때만 `PENDING` 으로 되돌린다. */
    fun releaseClaim(id: String): Boolean

    /**
     * 승인을 쓰기 요청 하나([requestHash])에 묶습니다. 아직 묶이지 않았으면 묶고, 같은 요청에 묶여 있으면 그대로 true 입니다.
     * 다른 요청에 묶여 있으면 false 입니다. 조건부 UPDATE 하나라 동시에 온 다른 요청은 행 잠금에서 기다린 뒤 false 를 받습니다.
     */
    fun bindRequest(id: String, requestHash: String): Boolean
}
