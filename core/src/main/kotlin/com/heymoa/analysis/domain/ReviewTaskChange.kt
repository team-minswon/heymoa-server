package com.heymoa.analysis.domain

import com.heymoa.shared.domain.KnowledgeTaskStatus
import java.time.LocalDate

/** 승인 때 적용할 기존 할 일 변경 초안입니다. 바깥 null 은 미변경, 안쪽 value null 은 해제입니다. */
data class ReviewTaskChange(
    val expectedRevision: Long,
    val status: KnowledgeTaskStatus? = null,
    val assignee: AssigneeValue? = null,
    val due: DueValue? = null,
) {
    data class AssigneeValue(val value: Assignee?)
    data class DueValue(val value: LocalDate?)
}
