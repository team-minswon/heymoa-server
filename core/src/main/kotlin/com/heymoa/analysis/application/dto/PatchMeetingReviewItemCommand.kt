package com.heymoa.analysis.application.dto

import com.heymoa.analysis.domain.Assignee
import com.heymoa.shared.application.FieldPatch
import java.time.LocalDate

/** 에이전트의 검토 항목 수정입니다. 판 없이 승인 카드가 바꾼 필드만 옵니다. null 인 필드는 지금 값을 그대로 둡니다. */
data class PatchMeetingReviewItemCommand(
    val userId: String,
    val noteId: String,
    val itemId: String,
    val content: FieldPatch<String>? = null,
    val included: FieldPatch<Boolean>? = null,
    val assignee: FieldPatch<Assignee?>? = null,
    val due: FieldPatch<LocalDate?>? = null,
)
