package com.heymoa.agentchat.domain

/**
 * 턴 하나의 수명. **연결 상태가 여기 안 나온다** — 브라우저가 끊긴 것은 구독 해제일 뿐이라
 * 이 표의 어느 값도 아니다.
 *
 * ```
 * IN_PROGRESS ──▶ WAITING_APPROVAL ──▶ IN_PROGRESS
 *      │                  │
 *      └──────┬───────────┘
 *             ▼
 *    COMPLETED · FAILED · CANCELLED   (터미널 — 여기서 다시 안 나간다)
 * ```
 *
 * **나머지 전이는 전부 없다.** `WAITING_APPROVAL`에서 터미널 셋으로는 간다 — 중지, 그리고
 * 재개 응답이 유실된 채 ai 가 끝까지 간 턴을 워치독이 굳히는 길이다. 막힌 것은
 * `WAITING_APPROVAL` → `WAITING_APPROVAL` 하나뿐이다(같은 카드의 재정산이 행을 두 벌 만든다).
 * 그 규칙이 사는 자리는 이 enum이 아니라 리포지토리의 조건부 UPDATE `where` 절이다 —
 * 로드 → 검사 → 저장은 같은 인스턴스 안에서만 유효한데, 이 표는 취소·워치독·릴레이 셋이
 * 같은 행을 노리는 것이 기본값이다.
 */
enum class AgentChatTurnStatus {
    IN_PROGRESS,

    /**
     * 승인 대기. **이 이슈에서 이 값을 세팅하는 곳은 아직 없다**(APP-487에서 붙는다).
     * 그래도 미리 두는 이유는 `uq_agent_chat_turns_live`가 처음부터 이 값을 덮어야 하기
     * 때문이다 — 나중에 부분 인덱스를 갈면 그 사이 진입한 턴이 제약 없이 샌다.
     *
     * **어떤 타임아웃 축에도 안 걸린다.** 워치독은 `IN_PROGRESS`만 시간을 잰다 — 사람이 한참
     * 뒤에 눌러도 정상이다. 탈출구는 「중지」와, 꼬리가 종료 프레임이면 굳히는 워치독이다. 둘 다
     * 확정 전이의 조건부 UPDATE가 이 상태도 받는다는 것 위에 선다.
     */
    WAITING_APPROVAL,
    COMPLETED,
    FAILED,
    CANCELLED,
    ;

    /** 확정된 상태. 여기서 다시 나가지 않는다. */
    val terminal: Boolean
        get() = this == COMPLETED || this == FAILED || this == CANCELLED

    companion object {
        /**
         * 아직 안 끝난 것. **`uq_agent_chat_turns_live`의 조건과 같은 집합이어야 한다** —
         * 갈리면 409가 새기 시작하고, 목록의 진행 배지가 끝난 턴을 도는 것으로 그린다.
         *
         * 값을 나열하지 않고 [terminal]에서 뒤집는다. 손으로 적은 목록이 둘이 되면 언젠가
         * 한쪽만 고쳐지는데, 그 갈라짐이 정확히 여기서 안 보인다.
         */
        val LIVE: List<AgentChatTurnStatus> = entries.filterNot { it.terminal }
    }
}
