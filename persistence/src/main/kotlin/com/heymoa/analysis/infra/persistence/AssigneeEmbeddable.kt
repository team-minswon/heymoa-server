package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.Assignee
import com.heymoa.analysis.domain.AssigneeType
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated

/** 할 일 담당의 JPA 매핑. 검토 항목·프로젝트 할 일·할 일 판이 `assignee_*` 열로 같이 쓴다. 도메인 값은 [Assignee] 다. */
@Embeddable
data class AssigneeEmbeddable(
    @Enumerated(EnumType.STRING) @Column(name = "assignee_type", length = 16) val type: AssigneeType,
    @Column(name = "assignee_id", length = 13) val id: String,
    @Column(name = "assignee_label", length = 8) val label: String? = null,
) {
    fun toDomain() = Assignee(type, id, label)

    companion object {
        fun from(assignee: Assignee) = AssigneeEmbeddable(assignee.type, assignee.id, assignee.label)
    }
}
