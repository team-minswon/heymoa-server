package com.heymoa.agentchat.domain

import java.time.Instant

/**
 * 질문 하나에 대한 에이전트 실행 하나. 연결이 아니라 행이다.
 *
 * 연결이 끊겨도 실행은 계속 돈다. 그래서 연결은 이 모델 어디에도 안 나온다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 매핑은 영속 모듈의 `AgentChatTurnEntity` 가 한다(APP-999). [id] 는 저장 전에는
 * null 이고 [createdAt]·[updatedAt] 은 저장 전에는 [Instant.EPOCH] 이다.
 *
 * **전이 메서드가 없고 [status]·[failureCode]·[heartbeatToken] 은 읽기만 한다.** 확정(`COMPLETED`·`FAILED`·`CANCELLED`)은 전부
 * `AgentChatTurnJpaRepository`의 조건부 UPDATE다 — 로드 → 검사 → 저장은 같은 인스턴스
 * 안에서만 유효해서, 워치독과 리더가 각자 로드하면 서로의 검사를 안 지나
 * last-write-wins가 된다.
 *
 * 그 경합이 이 표의 기본값이라(중지·워치독·리더 셋이 같은 행을 노린다) 예외 없이
 * 전부 SQL 이다. [ToolApproval]의 claim 전이가 같은 이유로 같은 모양이다.
 *
 * 여기 도메인 메서드를 남겨 두면 다음 사람이 그것을 쓴다. 불변식이 사는 자리는 SQL이다. 모델을 `save` 해도 이 세 열은
 * 처음 넣을 때만 쓰이고 그 뒤에는 쓰이지 않는다.
 */
class AgentChatTurn private constructor(
    val id: String?,
    val chatId: String,
    /** 처음 넣을 때는 늘 `IN_PROGRESS` 다. */
    val status: AgentChatTurnStatus,
    /** `FAILED`일 때만 채워진다. */
    val failureCode: TurnFailureCode?,
    /** 현재 AI 실행의 생존 키 값. null은 구 AI 또는 새 접수 응답을 기다리는 실행입니다. */
    val heartbeatToken: String?,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        fun start(chatId: String): AgentChatTurn =
            AgentChatTurn(null, chatId, AgentChatTurnStatus.IN_PROGRESS, null, null, Instant.EPOCH, Instant.EPOCH)

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
        fun restore(
            id: String,
            chatId: String,
            status: AgentChatTurnStatus,
            failureCode: TurnFailureCode?,
            heartbeatToken: String?,
            createdAt: Instant,
            updatedAt: Instant,
        ): AgentChatTurn = AgentChatTurn(id, chatId, status, failureCode, heartbeatToken, createdAt, updatedAt)
    }
}
