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
    RESOLVED,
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
