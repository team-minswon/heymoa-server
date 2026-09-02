package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.contextclassification.application.dto.ProposalChangedEvent
import com.heymoa.contextclassification.application.dto.TranscriptAnalysisRunAppliedEvent
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateOperation
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.contextclassification.domain.ContextEvidenceRole
import com.heymoa.contextclassification.domain.ProposalKey
import com.heymoa.contextclassification.domain.TranscriptAnalysisDropReason
import com.heymoa.contextclassification.domain.operation.Citation
import com.heymoa.contextclassification.domain.operation.CreateOperation
import com.heymoa.contextclassification.domain.operation.ProposalDelta
import com.heymoa.contextclassification.domain.operation.ProposalDraft
import com.heymoa.contextclassification.domain.operation.ReaffirmOperation
import com.heymoa.contextclassification.domain.operation.ResolveOperation
import com.heymoa.contextclassification.infra.persistence.TranscriptAnalysisRunJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import io.micrometer.core.instrument.Metrics
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.time.Duration
import java.time.Instant

@RecordApplicationEvents
class PublishTranscriptAnalysisRunServiceIT(
    private val applyService: ApplyTranscriptAnalysisRunService,
    private val publishService: PublishTranscriptAnalysisRunService,
    private val viewerQueryDao: ProposalViewerQueryDao,
    private val runJpaRepository: TranscriptAnalysisRunJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionJpaRepository,
    private val segmentRepository: TranscriptSegmentJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `변경 하나가 노트 토픽 이벤트가 되고 run 끝에 구간 이벤트가 따라오며 두 번 보내지 않는다`(events: ApplicationEvents) {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "r1",
                1,
                2,
                delta(
                    CreateOperation,
                    kind = ContextCandidateKind.QUESTION,
                    content = "질문?",
                    citations = supports(segments[0]),
                ),
            ),
        )
        val question = viewerQueryDao.findAllByNoteId(noteId).proposals.single().proposalId
        applyService(
            command(
                noteId,
                "r2",
                3,
                3,
                delta(
                    ResolveOperation,
                    target = ProposalKey(question, 1),
                    results = listOf(ProposalDraft(ContextCandidateKind.DECISION, "답", supports(segments[2]), "{}")),
                ),
            ),
        )

        unpublish(noteId)
        assertThat(gauge(TranscriptAnalysisMetrics.PUBLISH_PENDING)).isEqualTo(2.0)
        assertThat(gauge(TranscriptAnalysisMetrics.PUBLISH_OLDEST_AGE)).isGreaterThanOrEqualTo(0.0)
        publishService(100)
        assertThat(gauge(TranscriptAnalysisMetrics.PUBLISH_PENDING)).isZero()

        val changed = events.stream(ProposalChangedEvent::class.java).toList()
        assertThat(changed.map { it.proposal.proposalId to it.proposal.revision }).containsExactly(
            question to 1L,
            question to 2L,
            changed[2].proposal.proposalId to 1L,
        )
        assertThat(changed[1].proposal.status).isEqualTo(ContextCandidateStatus.CLOSED)
        assertThat(changed[2].proposal.operation).isEqualTo(ContextCandidateOperation.RESOLVE)
        assertThat(changed[2].proposal.resolvesProposalId).isEqualTo(question)
        assertThat(changed[2].proposal.citations.single().text).isEqualTo("발화 3")
        val applied = events.stream(TranscriptAnalysisRunAppliedEvent::class.java).toList()
        assertThat(applied.map { it.range.runId to it.range.toSequence })
            .containsExactly(TestTsid.of("r1") to 2L, TestTsid.of("r2") to 3L)
        assertThat(applied.map { it.occurredAt }).containsExactlyElementsOf(applied.map { it.range.appliedAt })
        assertThat(runJpaRepository.findAll().filter { it.noteId == noteId }).allMatch { it.publishedAt != null }

        events.clear()
        publishService(100)
        assertThat(events.stream(ProposalChangedEvent::class.java).toList()).isEmpty()
    }

    @Test
    fun `릴레이 전에 REAFFIRM 이 끼어도 변경 이벤트는 그 변경 시점의 인용만 싣는다`(events: ApplicationEvents) {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "r1",
                1,
                1,
                delta(
                    CreateOperation,
                    kind = ContextCandidateKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
            ),
        )
        val proposal = viewerQueryDao.findAllByNoteId(noteId).proposals.single()
        applyService(
            command(
                noteId,
                "r2",
                2,
                2,
                delta(
                    ReaffirmOperation,
                    target = ProposalKey(proposal.proposalId, 1),
                    citations = supports(segments[1]),
                ),
            ),
        )

        unpublish(noteId)
        publishService(100)

        val created = events.stream(ProposalChangedEvent::class.java).toList().single()
        assertThat(created.proposal.citations.map { it.sequence }).containsExactly(1)
        assertThat(created.proposal.lastCitedSequence).isEqualTo(1)
        assertThat(viewerQueryDao.findAllByNoteId(noteId).proposals.single().lastCitedSequence).isEqualTo(2)
    }

    @Test
    fun `낼 것이 없는 run 도 표시되어 다시 집히지 않는다`(events: ApplicationEvents) {
        val (noteId, _) = note()
        val dropped = ApplyTranscriptAnalysisRunCommand(
            noteId,
            TestTsid.of("r-drop"),
            1,
            1,
            emptyList(),
            listOf(TranscriptAnalysisDropReason.SCHEMA_INVALID),
        )
        applyService(dropped)

        unpublish(noteId)
        publishService(100)

        assertThat(events.stream(ProposalChangedEvent::class.java).toList()).isEmpty()
        assertThat(events.stream(TranscriptAnalysisRunAppliedEvent::class.java).toList()).isEmpty()
        assertThat(checkNotNull(runJpaRepository.findById(dropped.runId).get()).publishedAt).isNotNull()
    }

    private fun gauge(name: String): Double = checkNotNull(Metrics.globalRegistry.find(name).gauge()).value()

    /** 커밋 직후 kick 이 먼저 표시하므로, 스위퍼 자체를 보려면 그것을 기다렸다가 다시 대기로 돌린다. */
    private fun unpublish(noteId: String) {
        val deadline = System.nanoTime() + KICK_TIMEOUT.toNanos()
        while (runJpaRepository.findAll().any { it.noteId == noteId && it.publishedAt == null }) {
            check(System.nanoTime() < deadline) { "kick 이 발행하지 않았습니다." }
            Thread.sleep(KICK_POLL_MILLIS)
        }
        jdbcTemplate.update("UPDATE transcript_analysis_runs SET published_at = NULL WHERE note_id = ?", noteId)
    }

    private fun note(): Pair<String, List<String>> {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.now().plusSeconds(60)).also {
                it.activate(Instant.now(), 0, 16_000, 1)
            },
        )
        val segments = (1..3).map { sequence ->
            requireNotNull(
                segmentRepository.saveAndFlush(
                    TranscriptSegment.create(
                        requireNotNull(session.id),
                        noteId,
                        sequence.toLong(),
                        "발화 $sequence",
                        sequence * 1000L,
                        sequence * 1000L + 900,
                    ),
                ).id,
            )
        }
        return noteId to segments
    }

    private fun command(noteId: String, runId: String, from: Long, to: Long, vararg deltas: ProposalDelta) =
        ApplyTranscriptAnalysisRunCommand(noteId, TestTsid.of(runId), from, to, deltas.toList(), emptyList())

    private fun delta(
        operation: com.heymoa.contextclassification.domain.operation.ProposalOperation,
        target: ProposalKey? = null,
        kind: ContextCandidateKind? = null,
        content: String? = null,
        results: List<ProposalDraft> = emptyList(),
        citations: List<Citation> = emptyList(),
    ) = ProposalDelta(operation, target, kind, content, results, citations, "{}", "{}")

    private fun supports(segmentId: String) = listOf(Citation(segmentId, ContextEvidenceRole.SUPPORTS, "{}"))

    private companion object {
        val KICK_TIMEOUT: Duration = Duration.ofSeconds(5)
        const val KICK_POLL_MILLIS = 20L
    }
}
