package com.heymoa.contextclassification.domain

import com.heymoa.common.infra.persistence.AuditableEntity
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "context_outbox_events")
class ContextOutboxEvent private constructor(
    @Column(name = "note_id", length = 13, nullable = false, updatable = false)
    val noteId: String,
    @Column(name = "run_id", length = 13, nullable = false, updatable = false)
    val runId: String,
    @Column(name = "change_id", updatable = false)
    val changeId: Long?,
) : AuditableEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(name = "published_at")
    var publishedAt: Instant? = null
        protected set

    @Column(name = "failed_at", updatable = false)
    val failedAt: Instant? = null

    @Column(name = "failure_code", length = 64, updatable = false)
    val failureCode: String? = null

    fun publish(at: Instant) {
        check(publishedAt == null) { "이미 발행한 outbox 행입니다." }
        publishedAt = at
    }

    companion object {
        fun forChange(noteId: String, runId: String, changeId: Long): ContextOutboxEvent =
            ContextOutboxEvent(noteId, runId, changeId)

        fun forRun(noteId: String, runId: String): ContextOutboxEvent = ContextOutboxEvent(noteId, runId, null)
    }
}
