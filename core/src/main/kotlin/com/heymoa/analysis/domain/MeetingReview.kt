package com.heymoa.analysis.domain

import com.heymoa.analysis.application.exception.MeetingReviewConfirmedException
import com.heymoa.analysis.application.exception.MeetingReviewConflictException
import java.time.Instant

/**
 * 노트당 하나인 회의 검토본. 항목 추가·교체와 검토본 판([revision]) 확인이 규칙이다.
 *
 * 순수 도메인 모델이다 — JPA 를 모른다. 항목 컬렉션의 cascade·고아 제거·정렬은 영속 모듈의 `MeetingReviewEntity` 가 맡는다(APP-983).
 * [id] 와 감사 시각은 저장 전에는 null 이고 저장소의 `save` 가 돌려준 인스턴스에 채워진다. 변경 감지로 저장되지 않으니
 * [add]·[replace]·[approve]·[linkTask] 한 곳이 `save` 를 명시한다.
 */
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

    /** 영속 모듈이 저장할 항목 행. 읽기만 한다. */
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

    /** 확정 트랜잭션이 승격한 할 일을 검토 항목에 잇는다. 동결 전에만 부른다. */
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

        /** 저장된 행에서 되살린다. 영속 모듈의 매핑만 부른다. */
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
