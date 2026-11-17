package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewConfirmedException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import java.time.Instant

class MeetingReview private constructor(
    val id: String?,
    val noteId: String,
    revision: Long,
    approvalId: String?,
    private val records: MutableList<MeetingReviewItemRecord>,
    val createdAt: Instant?,
    val updatedAt: Instant?,
) {
    var revision: Long = revision
        private set

    var approvalId: String? = approvalId
        private set

    val items: List<MeetingReviewItem>
        get() = records.map { it.toItem() }

    val itemRecords: List<MeetingReviewItemRecord>
        get() = records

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

    fun linkTask(itemId: String, taskId: String, taskRevision: Long) {
        requireEditable()
        records.single { it.itemId == itemId }.linkTask(taskId, taskRevision)
    }

    private fun requireEditable() {
        if (approvalId != null) throw MeetingReviewConfirmedException()
    }

    companion object {
        fun create(noteId: String, items: List<MeetingReviewItem>) = MeetingReview(
            null,
            noteId,
            1,
            null,
            items.map { MeetingReviewItemRecord.of(it) }.toMutableList(),
            null,
            null,
        )

        fun restore(
            id: String,
            noteId: String,
            revision: Long,
            approvalId: String?,
            records: List<MeetingReviewItemRecord>,
            createdAt: Instant,
            updatedAt: Instant,
        ) = MeetingReview(id, noteId, revision, approvalId, records.toMutableList(), createdAt, updatedAt)
    }
}
