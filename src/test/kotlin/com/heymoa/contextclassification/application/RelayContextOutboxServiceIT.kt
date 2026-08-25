package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ContextCandidateChangedEvent
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.JdbcTemplate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList

@Import(RelayContextOutboxServiceIT.EventTestConfig::class)
class RelayContextOutboxServiceIT(
    private val relayService: RelayContextOutboxService,
    private val startRunHandler: StartContextClassificationRunHandler,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val collector: EventCollector,
) : AbstractIntegrationTest() {
    @BeforeEach
    fun resetCollector() = collector.reset()

    @Test
    fun `발행 성공 뒤에만 publishedAt을 기록한다`() {
        val eventId = saveOutbox()

        relayService(10)

        assertThat(collector.events.map { it.eventId }).containsExactly(eventId)
        assertThat(publishedAt(eventId)).isNotNull()
        relayService(10)
        assertThat(collector.events.map { it.eventId }).containsExactly(eventId)
    }

    @Test
    fun `발행 실패는 outbox를 미발행으로 남겨 같은 id를 재시도한다`() {
        val eventId = saveOutbox()
        collector.fail = true

        assertThatThrownBy { relayService(10) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(publishedAt(eventId)).isNull()

        collector.fail = false
        relayService(10)
        assertThat(collector.events.map { it.eventId }).containsExactly(eventId, eventId)
        assertThat(publishedAt(eventId)).isNotNull()
    }

    private fun saveOutbox(): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val run = startRunHandler(noteId, TestTsid.of("relay-run"), "a".repeat(64))
        val eventId = TSID.Factory.getTsid().toString()
        jdbcTemplate.update(
            """INSERT INTO context_operation_events (run_id, output_ordinal, operation, created_at)
               VALUES (?, 0, 'CREATE', ?)""",
            run.id,
            OffsetDateTime.now(ZoneOffset.UTC),
        )
        jdbcTemplate.update(
            """INSERT INTO context_outbox_events
                (id, note_id, run_id, output_ordinal, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 0, 'CONTEXT_CANDIDATE_OPERATION_COMMITTED', 2, '{}', ?)""",
            eventId,
            noteId,
            run.id,
            OffsetDateTime.now(ZoneOffset.UTC),
        )
        return eventId
    }

    private fun publishedAt(eventId: String): OffsetDateTime? = jdbcTemplate.queryForObject(
        "SELECT published_at FROM context_outbox_events WHERE id = ?",
        { rs, _ -> rs.getObject(1, OffsetDateTime::class.java) },
        eventId,
    )

    class EventCollector {
        val events = CopyOnWriteArrayList<ContextCandidateChangedEvent>()
        var fail: Boolean = false

        @EventListener
        fun receive(event: ContextCandidateChangedEvent) {
            events += event
            if (fail) throw IllegalStateException("relay failure")
        }

        fun reset() {
            events.clear()
            fail = false
        }
    }

    @TestConfiguration
    class EventTestConfig {
        @Bean
        fun eventCollector() = EventCollector()
    }
}
