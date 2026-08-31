@file:Suppress("ktlint:standard:max-line-length")

package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyContextClassificationCommand
import com.heymoa.contextclassification.application.dto.ClassificationDelta
import com.heymoa.contextclassification.application.dto.ContextEvidence
import com.heymoa.contextclassification.application.dto.ContextLineSource
import com.heymoa.contextclassification.application.dto.ContextShortlistChannel
import com.heymoa.contextclassification.application.dto.RenderedContextLine
import com.heymoa.contextclassification.application.dto.ShortlistedContextCandidate
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import io.hypersistence.tsid.TSID
import org.springframework.jdbc.core.JdbcTemplate
import java.security.MessageDigest
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

internal class RelayContextOutboxFixtures(
    private val startRunHandler: StartContextClassificationRunHandler,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val applyService: ApplyContextClassificationRunService,
    private val snapshotService: GetContextClassificationSnapshotService,
    private val sessionRepository: TranscriptionSessionRepository,
    private val segmentRepository: TranscriptSegmentRepository,
) {
    fun saveMalformedOperation(): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val run = startRunHandler(noteId, TestTsid.of("relay-malformed"), "a".repeat(64))
        val eventId = TSID.Factory.getTsid().toString()
        val now = OffsetDateTime.now(ZoneOffset.UTC)
        jdbcTemplate.update(
            "INSERT INTO context_operation_events (run_id, output_ordinal, operation, created_at, note_id) VALUES (?, 0, 'CREATE', ?, ?)",
            run.id,
            now,
            noteId,
        )
        jdbcTemplate.update(
            """INSERT INTO context_outbox_events
                (id, note_id, run_id, output_ordinal, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 0, 'CONTEXT_CANDIDATE_OPERATION_COMMITTED', 2, '{}', ?)""",
            eventId,
            noteId,
            run.id,
            now,
        )
        return eventId
    }

    fun saveProjectionPoisonOperation(): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val runKey = "relay-projection-poison"
        val run = startRunHandler(noteId, TestTsid.of(runKey), "c".repeat(64))
        val eventId = TSID.Factory.getTsid().toString()
        val candidateId = TSID.Factory.getTsid().toString()
        val evidenceId = TSID.Factory.getTsid().toString()
        val missingSegmentId = TSID.Factory.getTsid().toString()
        val now = OffsetDateTime.now(ZoneOffset.UTC).withNano(0)
        jdbcTemplate.update(
            "INSERT INTO context_operation_events (run_id, output_ordinal, operation, created_at, note_id) VALUES (?, 0, 'CREATE', ?, ?)",
            run.id,
            now,
            noteId,
        )
        val payload = projectionPoisonPayload(
            eventId,
            TestTsid.of(runKey),
            noteId,
            candidateId,
            evidenceId,
            missingSegmentId,
            now,
        )
        jdbcTemplate.update(
            """INSERT INTO context_outbox_events
                (id, note_id, run_id, output_ordinal, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 0, 'CONTEXT_CANDIDATE_OPERATION_COMMITTED', 2, ?, ?)""",
            eventId,
            noteId,
            run.id,
            payload,
            now,
        )
        return eventId
    }

    fun saveBatch(
        runKey: String,
        occurredAt: OffsetDateTime = OffsetDateTime.now(ZoneOffset.UTC).withNano(0),
    ): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val normalizedRunKey = TestTsid.of(runKey)
        val run = startRunHandler(noteId, normalizedRunKey, "b".repeat(64))
        val eventId = TSID.Factory.getTsid().toString()
        val payload = """{"outboxEventId":"$eventId","runKey":"$normalizedRunKey","noteId":"$noteId","applyStatus":"APPLIED","fromSequence":1,"toSequence":1,"fromStartedAtMs":0,"toEndedAtMs":100,"rawDeltaSaturated":false,"semanticUnitSaturated":false,"appliedAt":"${occurredAt.toInstant()}"}"""
        jdbcTemplate.update(
            """INSERT INTO context_classification_batch_outbox_events
                (id, note_id, run_id, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 'CONTEXT_CLASSIFICATION_BATCH_APPLIED', 1, ?, ?)""",
            eventId,
            noteId,
            run.id,
            payload,
            occurredAt,
        )
        return eventId
    }

    fun saveMalformedBatch(occurredAt: OffsetDateTime): String {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val run = startRunHandler(noteId, TestTsid.of("relay-malformed-batch"), "e".repeat(64))
        val eventId = TSID.Factory.getTsid().toString()
        jdbcTemplate.update(
            """INSERT INTO context_classification_batch_outbox_events
                (id, note_id, run_id, type, event_version, payload, occurred_at)
               VALUES (?, ?, ?, 'CONTEXT_CLASSIFICATION_BATCH_APPLIED', 1, '{}', ?)""",
            eventId,
            noteId,
            run.id,
            occurredAt,
        )
        return eventId
    }

    fun source(): RelayContextSource {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = TranscriptionSession.create(noteId, Instant.now().plusSeconds(60))
        session.activate(Instant.now(), 0, 16_000, 1)
        val savedSession = sessionRepository.save(session)
        val segment = segmentRepository.save(
            TranscriptSegment.create(requireNotNull(savedSession.id), noteId, 1, "결정합니다", 0, 100),
        )
        return RelayContextSource(noteId, requireNotNull(segment.id))
    }

    fun apply(source: RelayContextSource, runKey: String, delta: ClassificationDelta): ContextClassificationRunResult {
        val snapshot = snapshotService(source.noteId, 0, 1, null)
        return applyService(
            ApplyContextClassificationCommand(
                noteId = source.noteId,
                runKey = TestTsid.of(runKey),
                payloadHash = runKey.padEnd(64, '0'),
                snapshotKey = snapshot.snapshotKey,
                fromSequence = 1,
                toSequence = 1,
                renderedLineMap = listOf(
                    RenderedContextLine(1, ContextLineSource.BATCH, source.segmentId, 1, 0, 5, sha("결정합니다")),
                ),
                deltas = listOf(delta),
                drops = emptyList(),
                partialInvalid = false,
                shortlist = snapshot.material.candidateHeads.map {
                    ShortlistedContextCandidate(it.ordinal, it.candidateId, ContextShortlistChannel.RECENT)
                },
            ),
        )
    }

    fun corruptEvidenceSequence(operationId: String) {
        jdbcTemplate.update(
            """UPDATE context_outbox_events
                  SET payload = jsonb_set(
                        jsonb_set(
                          jsonb_set(payload::jsonb, '{toRevision,createdSequence}', '2'),
                          '{toRevision,lastEvidenceSequence}', '2'
                        ),
                        '{evidenceLinks,0,sequence}', '2'
                      )::text
                WHERE id = ?""",
            operationId,
        )
    }

    fun markRunOutboxesPublished(runKey: String) {
        jdbcTemplate.update(
            """UPDATE context_outbox_events SET published_at = now()
                 WHERE run_id = (SELECT id FROM context_classification_runs WHERE run_key = ?)""",
            TestTsid.of(runKey),
        )
        markBatchPublished(runKey)
    }

    fun markBatchPublished(runKey: String) {
        jdbcTemplate.update(
            """UPDATE context_classification_batch_outbox_events SET published_at = now()
                 WHERE run_id = (SELECT id FROM context_classification_runs WHERE run_key = ?)""",
            TestTsid.of(runKey),
        )
    }

    fun operationEventId(runKey: String): String = requireNotNull(
        jdbcTemplate.queryForObject(
            """SELECT o.id FROM context_outbox_events o
                 JOIN context_classification_runs r ON r.id = o.run_id WHERE r.run_key = ?""",
            String::class.java,
            TestTsid.of(runKey),
        ),
    )

    fun batchEventId(runKey: String): String = requireNotNull(
        jdbcTemplate.queryForObject(
            """SELECT o.id FROM context_classification_batch_outbox_events o
                 JOIN context_classification_runs r ON r.id = o.run_id WHERE r.run_key = ?""",
            String::class.java,
            TestTsid.of(runKey),
        ),
    )

    fun occurredAt(table: String, eventId: String): OffsetDateTime = requireNotNull(
        jdbcTemplate.queryForObject(
            "SELECT occurred_at FROM $table WHERE id = ?",
            OffsetDateTime::class.java,
            eventId,
        ),
    )

    fun evidence() = listOf(ContextEvidence(ContextEvidenceRole.SUPPORTS, 1))

    fun terminal(table: String, eventId: String): List<Any?> = jdbcTemplate.queryForList(
        "SELECT published_at, failure_code FROM $table WHERE id = ?",
        eventId,
    ).single().values.toList()

    private fun projectionPoisonPayload(
        eventId: String,
        runKey: String,
        noteId: String,
        candidateId: String,
        evidenceId: String,
        missingSegmentId: String,
        occurredAt: OffsetDateTime,
    ) =
        """{"outboxEventId":"$eventId","operationEvent":{"runKey":"$runKey","outputOrdinal":0},"workspaceId":"0HZX2K7M9Q4AF","projectId":"0HZX2K7M9Q4AG","noteId":"$noteId","operation":"CREATE","fromRevision":null,"toRevision":{"candidateId":"$candidateId","revision":1,"kind":"DECISION","status":"OPEN","closeReason":null,"content":"결정","origin":"AI_CLASSIFIER","actorType":"AI","actorId":null,"sourceRunKey":"$runKey","workspaceId":"0HZX2K7M9Q4AF","projectId":"0HZX2K7M9Q4AG","noteId":"$noteId","createdSequence":1,"lastEvidenceSequence":1,"aiSemanticRevisionCount":0,"revisionSource":"LIVE","resolvesCandidateId":null,"createdAt":"${occurredAt.toInstant()}"},"resolution":null,"evidenceLinks":[{"evidenceLinkId":"$evidenceId","candidateId":"$candidateId","candidateRevision":1,"segmentId":"$missingSegmentId","sequence":1,"role":"SUPPORTS","source":"BATCH","line":1,"startOffset":0,"endOffset":2,"renderedTextHash":"${"a".repeat(
            64,
        )}"}],"contextAnchorLinks":[],"appliedAt":"${occurredAt.toInstant()}"}"""

    private fun sha(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())
        .joinToString("") { "%02x".format(it) }
}

internal data class RelayContextSource(val noteId: String, val segmentId: String)
