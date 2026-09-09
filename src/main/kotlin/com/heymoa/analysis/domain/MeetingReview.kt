package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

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
    var approvalRequestId: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    var items: List<MeetingReviewItem> = items.toList()
        protected set

    fun requireVersion(expected: Long) {
        if (revision != expected) throw MeetingReviewConflictException()
    }

    fun add(expected: Long, item: MeetingReviewItem) {
        requireEditable()
        requireVersion(expected)
        check(items.none { it.itemId == item.itemId })
        items = items + item
        revision++
    }

    fun replace(expected: Long, expectedItem: Long, replacement: MeetingReviewItem) {
        requireEditable()
        requireVersion(expected)
        val current = items.single { it.itemId == replacement.itemId }
        if (current.revision != expectedItem) throw MeetingReviewConflictException()
        if (current == replacement) return
        items =
            items.map { if (it.itemId == replacement.itemId) replacement.copy(revision = current.revision + 1) else it }
        revision++
    }

    fun approve(requestId: String) {
        requireEditable()
        approvalRequestId = requestId
    }

    private fun requireEditable() {
        if (approvalRequestId != null) throw MeetingReviewConflictException()
    }

    companion object {
        fun create(noteId: String, items: List<MeetingReviewItem>) = MeetingReview(noteId, items)
    }
}
