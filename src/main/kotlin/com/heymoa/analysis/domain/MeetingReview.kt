package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "meeting_reviews")
class MeetingReview private constructor(
    @Column(length = 13, nullable = false, updatable = false) val noteId: String,
    items: List<MeetingReviewItem>,
) : AuditableEntity() {
    @Id @Tsid
    @Column(length = 13)
    val id: String? = null

    @Column(nullable = false)
    var revision: Long = 1
        protected set

    @Column(length = 13)
    var approvalId: String? = null
        protected set

    @OneToMany(cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.EAGER)
    @JoinColumn(name = "review_id", nullable = false, updatable = false)
    @OrderBy("itemId ASC")
    protected val records: MutableList<MeetingReviewItemRecord> =
        items.map { MeetingReviewItemRecord.of(it) }.toMutableList()

    val items: List<MeetingReviewItem>
        get() = records.map { it.toItem() }

    fun requireVersion(expected: Long) {
        if (revision != expected) throw MeetingReviewConflictException()
    }

    fun add(expected: Long, item: MeetingReviewItem) {
        requireEditable()
        requireVersion(expected)
        check(records.none { it.itemId == item.itemId })
        records += MeetingReviewItemRecord.of(item)
        revision++
    }

    fun replace(expected: Long, expectedItem: Long, replacement: MeetingReviewItem) {
        requireEditable()
        requireVersion(expected)
        val record = records.single { it.itemId == replacement.itemId }
        val current = record.toItem()
        if (current.revision != expectedItem) throw MeetingReviewConflictException()
        if (current == replacement) return
        record.update(replacement.copy(revision = current.revision + 1))
        revision++
    }

    fun approve(requestId: String) {
        requireEditable()
        approvalId = requestId
    }

    /** 확정 트랜잭션이 편입한 할 일을 검토 항목에 잇는다. 동결 전에만 부른다. */
    fun linkTask(itemId: String, taskId: String, taskRevision: Long) {
        requireEditable()
        records.single { it.itemId == itemId }.linkTask(taskId, taskRevision)
    }

    /** 노드의 현재성만 끝낸다. 동결 규칙의 유일한 예외다 — 내용은 동결 뒤 바뀌지 않는다. */
    fun endItem(itemId: String, at: Instant, approvalId: String) {
        records.single { it.itemId == itemId }.end(at, approvalId)
    }

    private fun requireEditable() {
        if (approvalId != null) throw MeetingReviewConflictException()
    }

    companion object {
        fun create(noteId: String, items: List<MeetingReviewItem>) = MeetingReview(noteId, items)
    }
}
