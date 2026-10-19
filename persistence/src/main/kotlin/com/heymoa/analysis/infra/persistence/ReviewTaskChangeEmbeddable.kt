package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.ReviewTaskChange
import com.heymoa.shared.domain.KnowledgeTaskStatus
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.Embedded
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import java.time.LocalDate

/** 선택 행에 저장하는 업무 변경 초안입니다. given 열로 미변경과 해제를 구분합니다. */
@Embeddable
data class ReviewTaskChangeEmbeddable(
    @Column(name = "expected_task_revision") val expectedRevision: Long,
    @Enumerated(EnumType.STRING) @Column(name = "task_status", length = 16) val status: KnowledgeTaskStatus?,
    @Column(name = "task_assignee_given") val assigneeGiven: Boolean,
    @Embedded val assignee: AssigneeEmbeddable?,
    @Column(name = "task_due_given") val dueGiven: Boolean,
    @Column(name = "task_due_date") val due: LocalDate?,
) {
    fun toDomain() = ReviewTaskChange(
        expectedRevision,
        status,
        if (assigneeGiven) ReviewTaskChange.AssigneeValue(assignee?.toDomain()) else null,
        if (dueGiven) ReviewTaskChange.DueValue(due) else null,
    )

    companion object {
        fun from(change: ReviewTaskChange) = ReviewTaskChangeEmbeddable(
            change.expectedRevision,
            change.status,
            change.assignee != null,
            change.assignee?.value?.let(AssigneeEmbeddable::from),
            change.due != null,
            change.due?.value,
        )
    }
}
