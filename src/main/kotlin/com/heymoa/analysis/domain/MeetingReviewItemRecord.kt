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
