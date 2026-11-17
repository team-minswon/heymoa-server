package com.heymoa.project.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.application.FieldPatch
import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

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
