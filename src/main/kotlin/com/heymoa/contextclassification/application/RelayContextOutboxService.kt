package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateChangedEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime
import java.time.ZoneOffset

@Service
class RelayContextOutboxService(
    private val jdbcTemplate: JdbcTemplate,
    private val eventPublisher: ApplicationEventPublisher,
) {
    @Transactional
    operator fun invoke(limit: Int) {
        require(limit > 0)
        val events = jdbcTemplate.query(
            """SELECT id, note_id, run_id, payload
                 FROM context_outbox_events
                WHERE published_at IS NULL
                ORDER BY occurred_at, id
                FOR UPDATE SKIP LOCKED
                LIMIT ?""",
            { rs, _ ->
                ContextCandidateChangedEvent(
                    eventId = rs.getString("id"),
                    noteId = rs.getString("note_id"),
                    runId = rs.getString("run_id"),
                    payload = rs.getString("payload"),
                )
            },
            limit,
        )
        events.forEach { event ->
            eventPublisher.publishEvent(event)
            jdbcTemplate.update(
                "UPDATE context_outbox_events SET published_at = ? WHERE id = ? AND published_at IS NULL",
                OffsetDateTime.now(ZoneOffset.UTC),
                event.eventId,
            )
        }
    }
}
