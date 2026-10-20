package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.domain.MeetingReviewItem
import com.heymoa.analysis.domain.MeetingReviewItemRecord
import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.shared.domain.ProposalKind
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
import java.time.LocalDate

/**
 * 검토 항목 행의 JPA 매핑이다. 규칙은 도메인 모델 [MeetingReviewItemRecord] 가 갖고, 여기는 열과 인용·선택 컬렉션만 안다.
 * 부모 [MeetingReviewEntity] 의 컬렉션이 cascade·고아 제거로 저장하므로 `review_id` 는 이 클래스에 없다.
 */
@Entity
@Table(name = "meeting_review_items")
class MeetingReviewItemEntity private constructor(
    @Id @Column(name = "item_id", length = 13) val itemId: String,
    @Enumerated(EnumType.STRING) @Column(length = 24, nullable = false, updatable = false) val kind: ProposalKind,
    @Embedded val originalProposalRef: ReviewOriginalProposalRefEmbeddable?,
    @Column(length = 13, updatable = false) val authoredByUserId: String?,
    @Column(updatable = false) val topicOrdinal: Int?,
    @Column(length = 13, updatable = false) val topicAgendaId: String?,
) : AuditableJpaEntity() {
    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(columnDefinition = "TEXT", nullable = false)
    var content: String = ""
        protected set

    @Column(nullable = false)
    var included: Boolean = true
        protected set

    @Column(nullable = false)
    var projectSelected: Boolean = false
        protected set

    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "meeting_review_item_citations", joinColumns = [JoinColumn(name = "item_id")])
    protected val citations: MutableSet<ReviewCitationEmbeddable> = mutableSetOf()

    /** 인용과 같은 이유로 EAGER 다 — 검토본은 조회·수정·확정이 항목과 선택을 늘 함께 쓴다. */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "meeting_review_item_decisions", joinColumns = [JoinColumn(name = "item_id")])
    protected val decisions: MutableSet<ReviewDecisionEmbeddable> = mutableSetOf()

    @Column(nullable = false)
    var edited: Boolean = false
        protected set

    @Embedded
    var assignee: AssigneeEmbeddable? = null
        protected set

    @Column(name = "due_date")
    var due: LocalDate? = null
        protected set

    @Column(length = 13)
    var taskId: String? = null
        protected set

    var taskRevision: Long? = null
        protected set

    var endedAt: Instant? = null
        protected set

    @Column(length = 13)
    var endedByApprovalId: String? = null
        protected set

    /**
     * 검토본을 저장할 때 옮기는 값. 종료 열([endedAt]·[endedByApprovalId])은 노드로서 끝낼 때만 쓰므로 여기서 건드리지 않는다.
     * 인용·선택은 같으면 건드리지 않아 컬렉션 행이 다시 쓰이지 않는다.
     */
    fun reflect(record: MeetingReviewItemRecord) {
        revision = record.revision
        content = record.content
        included = record.included
        projectSelected = record.projectSelected
        record.citations.map(ReviewCitationEmbeddable::from).toSet().let {
            if (it != citations) {
                citations.clear()
                citations.addAll(it)
            }
        }
        record.decisions.map(ReviewDecisionEmbeddable::from).toSet().let {
            if (it != decisions) {
                decisions.clear()
                decisions.addAll(it)
            }
        }
        edited = record.edited
        assignee = record.assignee?.let(AssigneeEmbeddable::from)
        due = record.due
        taskId = record.taskId
        taskRevision = record.taskRevision
    }

    /** 노드를 끝낸 기록만 옮긴다. 검토본 저장([reflect])과 겹치는 열이 없다. */
    fun reflectEnd(record: MeetingReviewItemRecord) {
        endedAt = record.endedAt
        endedByApprovalId = record.endedByApprovalId
    }

    fun toDomain(): MeetingReviewItemRecord = MeetingReviewItemRecord.restore(
        MeetingReviewItem(
            itemId,
            revision,
            kind,
            content,
            included,
            citations.map { it.toDomain() },
            originalProposalRef?.toDomain(),
            authoredByUserId,
            edited,
            assignee?.toDomain(),
            due,
            decisions.map { it.toDomain() },
            topicOrdinal,
            topicAgendaId,
            projectSelected,
        ),
        taskId,
        taskRevision,
        endedAt,
        endedByApprovalId,
    )

    companion object {
        fun from(record: MeetingReviewItemRecord): MeetingReviewItemEntity = MeetingReviewItemEntity(
            record.itemId,
            record.kind,
            record.originalProposalRef?.let(ReviewOriginalProposalRefEmbeddable::from),
            record.authoredByUserId,
            record.topicOrdinal,
            record.topicAgendaId,
        ).also {
            it.reflect(record)
            it.reflectEnd(record)
        }
    }
}
