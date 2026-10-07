package com.heymoa.agentchat.domain

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.io.Serializable

/**
 * 승인 하나로 한 쓰기의 첫 응답. 같은 승인으로 다시 오면 서비스를 부르지 않고 이 응답을 돌려준다.
 *
 * 행은 코드가 만들지 않고 저장소의 조건부 INSERT 가 만든다 — 동시에 온 같은 요청을 PK 로 거르는 것이
 * 이 표의 일이라, 「읽고 없으면 save」로는 둘 다 통과한다. 그래서 팩토리가 없다.
 */
@Entity
@Table(name = "agent_chat_approval_executions")
class AgentApprovalExecution(
    @EmbeddedId
    val id: AgentApprovalExecutionId,
    /** 첫 응답의 HTTP 상태. 키를 잡은 트랜잭션이 끝에서 채우므로 커밋된 행에는 늘 있다. */
    @Column(name = "status_code")
    val statusCode: Int?,
    /** 첫 응답 본문(`AppResponse` JSON). [statusCode] 와 같이 채워진다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    val response: String?,
) {
    companion object {
        /** 단건 쓰기의 키. 일괄 쓰기는 항목 인덱스를 키로 쓴다. */
        const val SINGLE_ITEM_KEY = "single"
    }
}

@Embeddable
data class AgentApprovalExecutionId(
    @Column(name = "approval_id", length = 13, nullable = false)
    val approvalId: String,
    @Column(name = "item_key", length = 20, nullable = false)
    val itemKey: String,
) : Serializable
