package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.NoteContextCandidateChangedEvent
import com.heymoa.contextclassification.application.dto.NoteContextClassificationBatchAppliedEvent
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import java.util.concurrent.CopyOnWriteArrayList

class RelayContextOutboxEventCollector(private val jdbcTemplate: JdbcTemplate) {
    val events = CopyOnWriteArrayList<NoteContextClassificationBatchAppliedEvent>()
    val eventOrder = CopyOnWriteArrayList<String>()
    var fail: Boolean = false
    var failAtOrdinal: Int? = null
    var markConflictEventId: String? = null
    val candidateEvents = CopyOnWriteArrayList<NoteContextCandidateChangedEvent>()

    @EventListener
    fun receive(event: NoteContextClassificationBatchAppliedEvent) {
        events += event
        eventOrder += event.eventId
        if (fail) throw IllegalStateException("relay failure")
    }

    @EventListener
    fun receive(event: NoteContextCandidateChangedEvent) {
        candidateEvents += event
        eventOrder += event.eventId
        if (markConflictEventId == event.eventId) {
            jdbcTemplate.update(
                """UPDATE context_outbox_events
                      SET failed_at = now(), failure_code = 'PAYLOAD_DECODE_FAILED'
                    WHERE id = ?""",
                event.eventId,
            )
        }
        if (fail || failAtOrdinal == event.changeOrdinal) throw IllegalStateException("relay failure")
    }

    fun reset() {
        events.clear()
        eventOrder.clear()
        fail = false
        failAtOrdinal = null
        markConflictEventId = null
        candidateEvents.clear()
    }
}

@TestConfiguration
class RelayContextOutboxEventTestConfig {
    @Bean
    fun eventCollector(jdbcTemplate: JdbcTemplate) = RelayContextOutboxEventCollector(jdbcTemplate)
}
