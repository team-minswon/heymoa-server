package com.heymoa.project.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.common.application.FieldPatch
import com.heymoa.project.domain.KnowledgeTaskStatus
import java.time.LocalDate

/** 에이전트의 할 일 수정입니다. 판 없이 승인 카드가 바꾼 필드만 옵니다. null 인 필드는 지금 값을 그대로 둡니다. */
data class PatchProjectTaskCommand(
    val userId: String,
    val workspaceId: String,
    val projectId: String,
    val taskId: String,
    val content: FieldPatch<String>? = null,
    val taskStatus: FieldPatch<KnowledgeTaskStatus>? = null,
    val assignee: FieldPatch<Assignee?>? = null,
    val due: FieldPatch<LocalDate?>? = null,
)
