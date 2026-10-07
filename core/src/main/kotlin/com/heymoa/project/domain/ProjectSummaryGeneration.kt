package com.heymoa.project.domain

data class ProjectSummaryGeneration(
    val requestId: String,
    val descriptionRevision: Long,
    val approvalVersion: Long,
    // AI 계약의 열린 오류 코드 원문이며 서버의 AppErrorType과 별개입니다.
    val errorCode: String? = null,
    val unavailableReason: String? = null,
)
