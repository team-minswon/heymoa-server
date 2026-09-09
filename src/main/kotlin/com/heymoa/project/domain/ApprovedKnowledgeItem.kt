package com.heymoa.project.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.project.application.exception.ProjectKnowledgeConflictException
import com.heymoa.project.application.exception.ProjectKnowledgeItemInvalidException
import com.heymoa.proposal.domain.ProposalKind
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table

@Entity
@Table(name = "approved_knowledge_items")
class ApprovedKnowledgeItem private constructor(
    @Column(length = 13, nullable = false, updatable = false) val projectId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false) val kind: ProposalKind,
    content: String,
    current: Boolean,
    taskStatus: KnowledgeTaskStatus?,
    assigneeText: String?,
    dueText: String?,
    evidenceIds: List<String>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = content
        protected set

    @Column(nullable = false)
    var current: Boolean = current
        protected set

    @Enumerated(EnumType.STRING)
    @Column(length = 16)
    var taskStatus: KnowledgeTaskStatus? = taskStatus
        protected set

    @Column(columnDefinition = "TEXT")
    var assigneeText: String? = assigneeText
        protected set

    @Column(columnDefinition = "TEXT")
    var dueText: String? = dueText
        protected set

    @ElementCollection
    @CollectionTable(name = "approved_knowledge_item_evidence", joinColumns = [JoinColumn(name = "item_id")])
    @Column(name = "evidence_id", length = 13, nullable = false)
    protected val evidence: MutableSet<String> = evidenceIds.toMutableSet()

    val evidenceIds: List<String>
        get() = evidence.sorted()

    init {
        require(values().matchesKind(kind)) { "ACTION_ITEM 만 업무 상태를 가집니다." }
    }

    fun values() = ApprovedKnowledgeItemValues(content, current, taskStatus, assigneeText, dueText, evidenceIds)

    fun revise(expectedRevision: Long, next: ApprovedKnowledgeItemValues): Boolean {
        if (revision != expectedRevision) throw ProjectKnowledgeConflictException()
        if (!next.matchesKind(kind)) throw ProjectKnowledgeItemInvalidException()
        require(next.evidenceIds.containsAll(evidenceIds)) { "기존 근거는 뺄 수 없습니다." }
        if (values() == next.copy(evidenceIds = next.evidenceIds.sorted())) return false
        content = next.content
        current = next.current
        taskStatus = next.taskStatus
        assigneeText = next.assigneeText
        dueText = next.dueText
        evidence.clear()
        evidence.addAll(next.evidenceIds)
        revision++
        return true
    }

    companion object {
        fun create(
            projectId: String,
            kind: ProposalKind,
            content: String,
            current: Boolean = true,
            taskStatus: KnowledgeTaskStatus? = null,
            assigneeText: String? = null,
            dueText: String? = null,
            evidenceIds: List<String> = emptyList(),
        ) = ApprovedKnowledgeItem(
            projectId,
            kind,
            content,
            current,
            taskStatus,
            assigneeText,
            dueText,
            evidenceIds.toList(),
        )
    }
}
