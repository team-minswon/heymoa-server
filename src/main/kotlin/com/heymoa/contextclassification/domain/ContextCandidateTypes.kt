package com.heymoa.contextclassification.domain

enum class ContextCandidateKind {
    AGENDA,
    DECISION,
    ACTION_ITEM,
    ISSUE,
    QUESTION,
    STATUS_REPORT,
    INSIGHT,
}

enum class ContextCandidateStatus {
    OPEN,
    CLOSED,
}

enum class ContextCandidateCloseReason {
    RETRACTED,
    RESOLVED,
}

enum class ContextEvidenceRole {
    SUPPORTS,
    REFUTES,
    CONDITIONS,
    RETRACTS,
    REFERENCES,
}

/**
 * `context_operation_events.operation` 의 값 집합이다. viewer·WebSocket 이 쓰는
 * `ContextCandidateOperation` 과 달리 REAFFIRM 을 포함한다 — REAFFIRM 은 revision 을
 * 안 만들어 그 채널들에는 나가지 않고, operation 피드(APP-497)만 싣는다.
 */
enum class ContextOperationType {
    CREATE,
    AMEND,
    CORRECT,
    RETRACT,
    RESOLVE,
    REAFFIRM,
}
