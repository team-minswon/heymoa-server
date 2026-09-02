@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.CreateDelta
import com.heymoa.contextclassification.application.dto.ResolveDelta
import com.heymoa.contextclassification.application.dto.ResolveResult
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.annotation.Import
import org.springframework.dao.InvalidDataAccessApiUsageException
import org.springframework.jdbc.core.JdbcTemplate
import javax.sql.DataSource

@Import(RelayContextOutboxEventTestConfig::class)
class RelayContextOutboxServiceIT(
    private val relayService: RelayContextOutboxService,
    startRunHandler: StartContextClassificationRunHandler,
    fixtures: Fixtures,
    jdbcTemplate: JdbcTemplate,
    private val collector: RelayContextOutboxEventCollector,
    private val dataSource: DataSource,
    applyService: ApplyContextClassificationRunService,
    snapshotService: GetContextClassificationSnapshotService,
    sessionRepository: TranscriptionSessionRepository,
    segmentRepository: TranscriptSegmentRepository,
) : AbstractIntegrationTest() {
    private val outbox = RelayContextOutboxFixtures(
        startRunHandler,
        fixtures,
        jdbcTemplate,
        applyService,
        snapshotService,
        sessionRepository,
        segmentRepository,
    )

    @BeforeEach
    fun resetCollector() = collector.reset()

    @Test
    fun `손상 operation은 격리하고 뒤의 정상 batch는 발행한다`() {
        val malformedId = outbox.saveMalformedOperation()
        val batchId = outbox.saveBatch("relay-batch")

        relayService(10)

        assertThat(collector.events.map { it.eventId }).containsExactly(batchId)
        assertThat(outbox.terminal("context_outbox_events", malformedId))
            .containsExactly(null, "PAYLOAD_DECODE_FAILED")
        assertThat(outbox.terminal("context_classification_batch_outbox_events", batchId).first()).isNotNull()
    }

    @Test
    fun `사라진 세그먼트를 가리키는 근거는 빼고 발행한다 — 격리하지 않는다`() {
        val missingSegmentOperationId = outbox.saveProjectionPoisonOperation()
        val batchId = outbox.saveBatch("relay-after-projection-poison")

        relayService(10)

        assertThat(collector.events.map { it.eventId }).containsExactly(batchId)
        assertThat(collector.candidateEvents.map { it.eventId }).containsExactly(missingSegmentOperationId)
        assertThat(collector.candidateEvents.single().candidate.evidenceLinks).isEmpty()
        assertThat(outbox.terminal("context_outbox_events", missingSegmentOperationId).first()).isNotNull()
    }

    @Test
    fun `payload의 sequence가 어긋나도 전사 정본의 sequence로 발행한다`() {
        val source = outbox.source()
        outbox.apply(
            source,
            "relay-sequence-mismatch",
            CreateDelta(0, ContextCandidateKind.DECISION, "결정", outbox.evidence(), emptyList()),
        )
        val operationId = outbox.operationEventId("relay-sequence-mismatch")
        val batchId = outbox.batchEventId("relay-sequence-mismatch")
        outbox.corruptEvidenceSequence(operationId)

        relayService(10)

        assertThat(outbox.terminal("context_outbox_events", operationId).first()).isNotNull()
        assertThat(collector.events.map { it.eventId }).containsExactly(batchId)
        assertThat(collector.candidateEvents.single().candidate.evidenceLinks.single().sequence).isEqualTo(1L)
        val delivered = collector.eventOrder.size
        relayService(10)
        assertThat(collector.eventOrder).hasSize(delivered)
    }

    @Test
    fun `손상 batch 뒤의 실제 writer operation은 계속 발행한다`() {
        val source = outbox.source()
        outbox.apply(
            source,
            "relay-after-malformed-batch",
            CreateDelta(0, ContextCandidateKind.DECISION, "결정", outbox.evidence(), emptyList()),
        )
        val operationId = outbox.operationEventId("relay-after-malformed-batch")
        outbox.markBatchPublished("relay-after-malformed-batch")
        val malformedBatchId = outbox.saveMalformedBatch(
            outbox.occurredAt("context_outbox_events", operationId).minusSeconds(1),
        )

        relayService(10)

        assertThat(outbox.terminal("context_classification_batch_outbox_events", malformedBatchId))
            .containsExactly(null, "PAYLOAD_DECODE_FAILED")
        assertThat(collector.candidateEvents.map { it.eventId }).containsExactly(operationId)
        assertThat(outbox.terminal("context_outbox_events", operationId).first()).isNotNull()
    }

    @Test
    fun `동기 publisher 실패는 terminal 전이를 rollback하고 같은 id를 재시도한다`() {
        val eventId = outbox.saveBatch("relay-retry")
        collector.fail = true

        assertThatThrownBy { relayService(10) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(outbox.terminal("context_classification_batch_outbox_events", eventId))
            .containsExactly(null, null)

        collector.fail = false
        relayService(10)
        assertThat(collector.events.map { it.eventId }).containsExactly(eventId, eventId)
        assertThat(outbox.terminal("context_classification_batch_outbox_events", eventId).first()).isNotNull()
    }

    @Test
    fun `실제 RESOLVE 3-result의 두 번째 발행 실패는 전체 rollback 뒤 ordinal 전체를 재시도한다`() {
        val source = outbox.source()
        val questionId = outbox.apply(
            source,
            "relay-question",
            CreateDelta(0, ContextCandidateKind.QUESTION, "언제 배포합니까", outbox.evidence(), emptyList()),
        ).candidateIds.single()
        outbox.markRunOutboxesPublished("relay-question")
        outbox.apply(
            source,
            "relay-resolve",
            ResolveDelta(
                0,
                questionId,
                1,
                listOf(
                    ResolveResult(0, ContextCandidateKind.DECISION, "금요일 배포", outbox.evidence(), emptyList()),
                    ResolveResult(1, ContextCandidateKind.ACTION_ITEM, "민수가 배포", outbox.evidence(), emptyList()),
                    ResolveResult(2, ContextCandidateKind.ISSUE, "승인 필요", outbox.evidence(), emptyList()),
                ),
            ),
        )
        outbox.markBatchPublished("relay-resolve")
        val eventId = outbox.operationEventId("relay-resolve")
        collector.failAtOrdinal = 1

        assertThatThrownBy { relayService(10) }.isInstanceOf(IllegalStateException::class.java)
        assertThat(outbox.terminal("context_outbox_events", eventId)).containsExactly(null, null)
        assertThat(collector.candidateEvents.map { it.changeOrdinal }).containsExactly(0, 1)

        collector.failAtOrdinal = null
        relayService(10)
        assertThat(collector.candidateEvents.takeLast(4).map { it.changeOrdinal }).containsExactly(0, 1, 2, 3)
        assertThat(collector.candidateEvents.takeLast(4).map { it.eventId }).containsOnly(eventId)
        assertThat(outbox.terminal("context_outbox_events", eventId).first()).isNotNull()
    }

    @Test
    fun `markPublished guard 실패는 listener 변경까지 rollback해 pending을 보존한다`() {
        val source = outbox.source()
        outbox.apply(
            source,
            "relay-mark-failure",
            CreateDelta(0, ContextCandidateKind.DECISION, "결정", outbox.evidence(), emptyList()),
        )
        outbox.markBatchPublished("relay-mark-failure")
        val eventId = outbox.operationEventId("relay-mark-failure")
        collector.markConflictEventId = eventId

        assertThatThrownBy { relayService(10) }.isInstanceOf(InvalidDataAccessApiUsageException::class.java)

        assertThat(outbox.terminal("context_outbox_events", eventId)).containsExactly(null, null)
    }

    @Test
    fun `다른 connection이 advisory lock을 보유하면 조회 없이 즉시 no-op한다`() {
        val eventId = outbox.saveBatch("relay-locked")

        dataSource.connection.use { connection ->
            connection.autoCommit = false
            connection.prepareStatement("SELECT pg_advisory_xact_lock(459)").use { it.execute() }

            relayService(10)

            assertThat(collector.events).isEmpty()
            assertThat(outbox.terminal("context_classification_batch_outbox_events", eventId))
                .containsExactly(null, null)
            connection.commit()
        }

        relayService(10)
        assertThat(collector.events.map { it.eventId }).containsExactly(eventId)
    }

    @Test
    fun `같은 occurredAt의 두 table은 eventId tie-break 뒤 전체 limit을 적용한다`() {
        val source = outbox.source()
        outbox.apply(
            source,
            "relay-order",
            CreateDelta(0, ContextCandidateKind.DECISION, "결정", outbox.evidence(), emptyList()),
        )
        val operationId = outbox.operationEventId("relay-order")
        val batchId = outbox.batchEventId("relay-order")
        assertThat(outbox.occurredAt("context_outbox_events", operationId))
            .isEqualTo(outbox.occurredAt("context_classification_batch_outbox_events", batchId))
        assertThat(operationId).isLessThan(batchId)

        relayService(1)

        assertThat(collector.eventOrder).containsExactly(operationId)
        assertThat(outbox.terminal("context_classification_batch_outbox_events", batchId))
            .containsExactly(null, null)
    }
}
