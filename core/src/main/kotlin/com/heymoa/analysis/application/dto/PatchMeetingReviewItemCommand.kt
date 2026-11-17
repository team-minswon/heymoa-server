package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.application.FieldPatch
import java.time.LocalDate

data class PatchMeetingReviewItemCommand(
    val userId: String,
    val noteId: String,
    val itemId: String,
    val content: FieldPatch<String>? = null,
    val included: FieldPatch<Boolean>? = null,
    val assignee: FieldPatch<Assignee?>? = null,
    val due: FieldPatch<LocalDate?>? = null,
)
