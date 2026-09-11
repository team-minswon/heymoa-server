package com.heymoa.analysis.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import com.heymoa.proposal.domain.ProposalKind
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Embedded
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.Table
import org.hibernate.annotations.Fetch
import org.hibernate.annotations.FetchMode
import java.time.Instant

@Entity
@Table(name = "meeting_review_items")
class MeetingReviewItemRecord private constructor(
    @Id @Column(name = "item_id", length = 13) val itemId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false) val kind: ProposalKind,
    @Embedded val originalProposalRef: ReviewOriginalProposalRef?,
    @Column(length = 13, updatable = false) val authoredByUserId: String?,
    item: MeetingReviewItem,
) : AuditableEntity() {
    @Column(nullable = false)
    var revision: Long = item.revision
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = item.content
        protected set

    @Column(nullable = false)
    var included: Boolean = item.included
        protected set

    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "meeting_review_item_citations", joinColumns = [JoinColumn(name = "item_id")])
    protected val citations: MutableSet<ReviewCitation> = item.citations.toMutableSet()

    @Column(nullable = false)
    var edited: Boolean = item.edited
        protected set

    @Column(columnDefinition = "TEXT")
    var assigneeText: String? = item.assigneeText
        protected set

    @Column(columnDefinition = "TEXT")
    var dueText: String? = item.dueText
        protected set

    /** 확정이 이 항목을 편입한 할 일과 그 판. 할 일 항목이거나 할 일 변경의 지지 항목일 때만 있다. */
    @Column(length = 13)
    var taskId: String? = null
        protected set

    var taskRevision: Long? = null
        protected set

    /** 지식 노드의 현재성이 끝난 시각. 동결 뒤에도 바뀔 수 있는 값은 이것과 [endedByApprovalId] 뿐이다. */
    var endedAt: Instant? = null
        protected set

    @Column(length = 13)
    var endedByApprovalId: String? = null
        protected set

    fun linkTask(taskId: String, taskRevision: Long) {
        this.taskId = taskId
        this.taskRevision = taskRevision
    }

    /** 이미 끝난 노드는 처음 끝낸 확정을 유지한다. */
    fun end(at: Instant, approvalId: String) {
        if (endedAt != null) return
        endedAt = at
        endedByApprovalId = approvalId
    }

    fun toItem() = MeetingReviewItem(
        itemId,
        revision,
        kind,
        content,
        included,
        citations.sortedWith(compareBy({ it.segmentId }, { it.role })),
        originalProposalRef,
        authoredByUserId,
        edited,
        assigneeText,
        dueText,
    )

    fun update(next: MeetingReviewItem) {
        require(next.itemId == itemId && next.kind == kind && next.originalProposalRef == originalProposalRef) {
            "검토 항목의 정체성은 바꿀 수 없습니다."
        }
        revision = next.revision
        content = next.content
        included = next.included
        citations.clear()
        citations.addAll(next.citations)
        edited = next.edited
        assigneeText = next.assigneeText
        dueText = next.dueText
    }

    companion object {
        fun of(item: MeetingReviewItem) =
            MeetingReviewItemRecord(item.itemId, item.kind, item.originalProposalRef, item.authoredByUserId, item)
    }
}
