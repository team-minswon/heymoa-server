package com.heymoa.agentchat.domain

/**
 * 승인 하나로 한 쓰기의 첫 응답. 같은 승인으로 다시 오면 서비스를 부르지 않고 이 응답을 돌려줍니다.
 *
 * 행은 코드가 만들지 않고 저장소의 조건부 INSERT 가 만듭니다 — 동시에 온 같은 요청을 PK 로 거르는 것이
 * 이 표의 일이라, 「읽고 없으면 save」로는 둘 다 통과합니다. 그래서 팩토리가 없고 영속 모듈이 읽은 값만 담습니다.
 */
class AgentApprovalExecution(
    val approvalId: String,
    /** 단건 쓰기는 [SINGLE_ITEM_KEY], 일괄 쓰기는 항목 인덱스입니다. */
    val itemKey: String,
    /** 첫 응답의 HTTP 상태. 키를 잡은 트랜잭션이 끝에서 채우므로 커밋된 행에는 늘 있습니다. */
    val statusCode: Int?,
    /** 첫 응답 본문(`AppResponse` JSON). [statusCode] 와 같이 채워집니다. */
    val response: String?,
) {
    companion object {
        /** 단건 쓰기의 키. 일괄 쓰기는 항목 인덱스를 키로 씁니다. */
        const val SINGLE_ITEM_KEY = "single"
    }
}
