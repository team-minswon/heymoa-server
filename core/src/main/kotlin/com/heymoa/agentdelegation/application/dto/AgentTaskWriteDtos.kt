package com.heymoa.agentdelegation.application.dto

import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

/** 외부 에이전트가 만들 할 일 하나(APP-1461). [assigneeId] 는 계정이나 임시 참여자의 id 이고, 없으면 담당 없이 만든다. */
data class AgentTaskCreateItem(
    val projectId: String,
    val content: String,
    val assigneeId: String?,
    val due: LocalDate?,
)

/**
 * 외부 에이전트가 고칠 할 일 하나(APP-1461). [revision] 은 에이전트가 읽은 판이고 지금 판과 다르면 거절한다. 나머지는 보낸
 * 것만 지금 값에 얹는다 — null 이면 그 필드를 건드리지 않는다. 담당·기한은 [AgentTaskChange] 의 값이 null 이면 비운다.
 */
data class AgentTaskUpdateItem(
    val projectId: String,
    val taskId: String,
    val revision: Long,
    val content: String?,
    val status: KnowledgeTaskStatus?,
    val assigneeId: AgentTaskChange<String?>?,
    val due: AgentTaskChange<LocalDate?>?,
)

/** 보낸 필드. 감싸서 「안 보냄」(null)과 「비움」(값이 null)을 가른다. */
data class AgentTaskChange<T>(val value: T)

/** 항목 하나의 결과. 입력 순서의 [index] 로 돌려준다. 실패면 [failure] 만 있다. */
data class AgentTaskWriteResult(
    val index: Int,
    val taskId: String?,
    val revision: Long?,
    val failure: AgentTaskWriteFailure?,
)

enum class AgentTaskWriteFailure {
    /** 읽은 판이 지금 판과 다르다. 다시 읽고 고친다. */
    CONFLICT,

    /** 프로젝트·할 일이 없거나 맡은 워크스페이스 밖이다. 둘을 가르지 않는다 — 남의 id 가 있는지 떠볼 수 없게. */
    NOT_FOUND,

    /** 담당이 그 워크스페이스 사람이 아니거나 내용이 비었다. */
    INVALID,
}
