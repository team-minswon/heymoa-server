package com.heymoa.contextclassification.infra.persistence

import com.heymoa.contextclassification.application.ContextOutboxDeliveryRepository
import com.heymoa.contextclassification.application.ContextOutboxFailureCode
import com.heymoa.contextclassification.application.ContextOutboxRow
import com.heymoa.contextclassification.application.ContextOutboxSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Repository
class ContextOutboxDeliveryRepositoryImpl(private val jdbcTemplate: JdbcTemplate) : ContextOutboxDeliveryRepository {
    override fun lockPending(limit: Int): List<ContextOutboxRow> {
        require(limit > 0)
        val acquired = requireNotNull(
            jdbcTemplate.queryForObject("SELECT pg_try_advisory_xact_lock(?)", Boolean::class.java, ADVISORY_LOCK_KEY),
        )
        if (!acquired) return emptyList()
        val operations = query(OPERATION_PENDING_SQL, ContextOutboxSource.OPERATION, limit)
        val batches = query(BATCH_PENDING_SQL, ContextOutboxSource.BATCH, limit)
        return (operations + batches).sortedWith(
            compareBy(ContextOutboxRow::occurredAt, ContextOutboxRow::id),
        ).take(limit)
    }

    override fun markPublished(row: ContextOutboxRow, publishedAt: Instant) {
        updateTerminal(row, "published_at = ?", publishedAt.atOffset(ZoneOffset.UTC))
    }

    override fun markFailed(row: ContextOutboxRow, failedAt: Instant, failureCode: ContextOutboxFailureCode) {
        val updated = jdbcTemplate.update(
            "UPDATE ${table(
                row.source,
            )} SET failed_at = ?, failure_code = ? WHERE id = ? AND published_at IS NULL AND failed_at IS NULL",
            failedAt.atOffset(ZoneOffset.UTC),
            failureCode.name,
            row.id,
        )
        check(updated == 1) { "outbox failure terminal 전이에 실패했습니다" }
    }

    private fun updateTerminal(row: ContextOutboxRow, assignment: String, value: Any) {
        val updated = jdbcTemplate.update(
            "UPDATE ${table(row.source)} SET $assignment WHERE id = ? AND published_at IS NULL AND failed_at IS NULL",
            value,
            row.id,
        )
        check(updated == 1) { "outbox publish terminal 전이에 실패했습니다" }
    }

    private fun query(sql: String, source: ContextOutboxSource, limit: Int): List<ContextOutboxRow> =
        jdbcTemplate.query(
            sql,
            { rs, _ ->
                ContextOutboxRow(
                    source = source,
                    id = rs.getString("id"),
                    noteId = rs.getString("note_id"),
                    runId = rs.getString("run_id"),
                    runKey = rs.getString("run_key"),
                    outputOrdinal = rs.getObject("output_ordinal")?.let { rs.getInt("output_ordinal") },
                    type = rs.getString("type"),
                    eventVersion = rs.getInt("event_version"),
                    payload = rs.getString("payload"),
                    occurredAt = rs.getObject("occurred_at", OffsetDateTime::class.java).toInstant(),
                )
            },
            limit,
        )

    private fun table(source: ContextOutboxSource) = when (source) {
        ContextOutboxSource.OPERATION -> "context_outbox_events"
        ContextOutboxSource.BATCH -> "context_classification_batch_outbox_events"
    }

    private companion object {
        const val ADVISORY_LOCK_KEY = 459L
        const val OPERATION_PENDING_SQL = """
            SELECT o.id, o.note_id, o.run_id, r.run_key, o.output_ordinal,
                   o.type, o.event_version, o.payload, o.occurred_at
              FROM context_outbox_events o
              JOIN context_classification_runs r ON r.id = o.run_id
             WHERE o.published_at IS NULL AND o.failed_at IS NULL
             ORDER BY o.occurred_at, o.id
             FOR UPDATE OF o SKIP LOCKED
             LIMIT ?
        """
        const val BATCH_PENDING_SQL = """
            SELECT o.id, o.note_id, o.run_id, r.run_key, NULL::INTEGER AS output_ordinal,
                   o.type, o.event_version, o.payload, o.occurred_at
              FROM context_classification_batch_outbox_events o
              JOIN context_classification_runs r ON r.id = o.run_id
             WHERE o.published_at IS NULL AND o.failed_at IS NULL
             ORDER BY o.occurred_at, o.id
             FOR UPDATE OF o SKIP LOCKED
             LIMIT ?
        """
    }
}
