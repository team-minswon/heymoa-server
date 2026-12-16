package com.heymoa.proposal.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.dto.TranscriptAnalysisSnapshotQuery
import com.heymoa.proposal.domain.operation.AmendOperation
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalDraft
import com.heymoa.proposal.domain.operation.ReaffirmOperation
import com.heymoa.proposal.domain.operation.ResolveOperation
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.ProposalOperationKind
import com.heymoa.shared.domain.ProposalStatus
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import tools.jackson.databind.ObjectMapper
import java.time.Instant

class ProposalReadModelIT(
    private val applyService: ApplyTranscriptAnalysisRunService,
    private val viewerQueryDao: ProposalViewerQueryDao,
    private val feedQueryDao: ProposalChangeFeedQueryDao,
    private val snapshotService: GetTranscriptAnalysisSnapshotService,
    private val ledgerQueryDao: AnalysisCandidateLedgerQueryDao,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionStore,
    private val segmentRepository: TranscriptSegmentStore,
    private val objectMapper: ObjectMapper,
) : AbstractIntegrationTest() {
    @Test
    fun `뷰어·피드·스냅샷·분석 원장이 같은 원장을 다르게 읽는다`() {
        val (noteId, segments) = note()
        val metadata = """{"channel": "RECENT"}"""
        applyService(
            command(
                noteId,
                "r1",
                1,
                2,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
                delta(
                    CreateOperation,
                    kind = ProposalKind.QUESTION,
                    content = "질문?",
                    citations = supports(segments[1]),
                ),
            ),
        )
        val (decision, question) = viewerQueryDao.findAllByNoteId(noteId).proposals.map { it.proposalId }
        applyService(
            command(
                noteId,
                "r2",
                3,
                4,
                delta(
                    AmendOperation,
                    target = key(decision, 1),
                    content = "결정 수정",
                    citations = supports(segments[2]),
                    metadata = metadata,
                ),
                delta(
                    ResolveOperation,
                    target = key(question, 1),
                    results = listOf(ProposalDraft(ProposalKind.INSIGHT, "답", supports(segments[3]), empty())),
                ),
            ),
        )
        applyService(
            command(
                noteId,
                "r3",
                5,
                5,
                delta(
                    ReaffirmOperation,
                    target = key(decision, 2),
                    citations = listOf(Citation(segments[4], CitationRole.SUPPORTS, metadata)),
                ),
            ),
        )

        val viewer = viewerQueryDao.findAllByNoteId(noteId)
        assertThat(viewer.proposals.map { Triple(it.proposalId, it.revision, it.status) }).containsExactly(
            Triple(decision, 2L, ProposalStatus.OPEN),
            Triple(question, 2L, ProposalStatus.CLOSED),
            Triple(viewer.proposals[2].proposalId, 1L, ProposalStatus.OPEN),
        )
        val head = viewer.proposals[0]
        assertThat(head.operation).isEqualTo(ProposalOperationKind.AMEND)
        assertThat(head.lastCitedSequence).isEqualTo(5)
        assertThat(head.aiSemanticRevisionCount).isEqualTo(1)
        assertThat(head.citations.map { it.sequence }).containsExactly(3, 5)
        assertThat(viewer.proposals[2].resolvesProposalId).isEqualTo(question)
        assertThat(viewer.runs.map { it.runId to it.applyStatus }).containsExactly(
            TestTsid.of("r1") to TranscriptAnalysisRunStatus.APPLIED,
            TestTsid.of("r2") to TranscriptAnalysisRunStatus.APPLIED,
            TestTsid.of("r3") to TranscriptAnalysisRunStatus.APPLIED,
        )
        assertThat(viewer.runs[0].fromStartedAtMs).isEqualTo(1000)

        val history = checkNotNull(viewerQueryDao.findRevisions(noteId, decision))
        assertThat(history.revisions.map { it.revision to it.operation })
            .containsExactly(1L to ProposalOperationKind.CREATE, 2L to ProposalOperationKind.AMEND)
        assertThat(history.revisions[0].lastCitedSequence).isEqualTo(1)

        val feed = feedQueryDao.findChangesAfter(noteId, null, 10)
        assertThat(feed.map { it.operation }).containsExactly("CREATE", "CREATE", "AMEND", "RESOLVE", "REAFFIRM")
        assertThat(objectMapper.readTree(feed[2].metadata)).isEqualTo(objectMapper.readTree(metadata))
        assertThat(feed[2].revisions.single().citations.map { it.sequence }).containsExactly(3)
        assertThat(feed[3].proposalId).isEqualTo(question)
        assertThat(feed[3].revisions.map { it.revision }).containsExactly(2, 1)
        assertThat(feed[4].addedCitationsRevision).isEqualTo(2)
        assertThat(
            objectMapper.readTree(feed[4].addedCitations.single().metadata),
        ).isEqualTo(objectMapper.readTree(metadata))
        assertThat(feedQueryDao.findChangesAfter(noteId, feed[3].cursor, 10)).hasSize(1)

        val snapshot = snapshotService(noteId, TranscriptAnalysisSnapshotQuery(3, 5, 1))
        assertThat(snapshot.contextWindow.map { it.sequence }).containsExactly(1, 2, 3)
        assertThat(snapshot.batch.map { it.sequence }).containsExactly(4, 5)
        assertThat(snapshot.proposals.map { it.proposalId to it.lastCitedSequence })
            .containsExactly(decision to 5L, viewer.proposals[2].proposalId to 4L)

        val ledger = ledgerQueryDao.findCurrentByNoteId(noteId)
        assertThat(ledger.map { it.candidateId to it.revision }).containsExactly(
            decision to 2L,
            question to 2L,
            viewer.proposals[2].proposalId to 1L,
        )
        assertThat(ledger[0].evidenceLinks.map { it.sequence }).containsExactly(3, 5)
        assertThat(ledger[1].evidenceLinks).isEmpty()
    }

    @Test
    fun `제안 목록은 전사 tokens 를 읽지 않는다`() {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "r1",
                1,
                2,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
            ),
        )

        val segmentQueries = sqlOf { viewerQueryDao.findAllByNoteId(noteId) }
            .filter { it.contains("from transcript_segments") }

        assertThat(segmentQueries).isNotEmpty().noneMatch { it.contains("tokens") }
    }

    private fun sqlOf(block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger("org.hibernate.SQL") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val level = logger.level
        logger.level = Level.DEBUG
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
            logger.level = level
        }
        return appender.list.map { it.formattedMessage }
    }

    private fun note(): Pair<String, List<String>> {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(noteId, null, Instant.now().plusSeconds(60)).also {
                it.activate(Instant.now(), 0, 16_000, 1)
            },
        )
        val segments = (1..5).map { sequence ->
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

    private fun key(proposalId: String, revision: Long) = com.heymoa.proposal.domain.ProposalKey(proposalId, revision)

    private fun command(noteId: String, runId: String, from: Long, to: Long, vararg deltas: ProposalDelta) =
        ApplyTranscriptAnalysisRunCommand(noteId, TestTsid.of(runId), from, to, deltas.toList(), emptyList())

    private fun delta(
        operation: com.heymoa.proposal.domain.operation.ProposalOperation,
        target: com.heymoa.proposal.domain.ProposalKey? = null,
        kind: ProposalKind? = null,
        content: String? = null,
        results: List<ProposalDraft> = emptyList(),
        citations: List<Citation> = emptyList(),
        metadata: String = empty(),
    ) = ProposalDelta(operation, target, kind, content, results, citations, metadata, empty())

    private fun supports(segmentId: String) = listOf(Citation(segmentId, CitationRole.SUPPORTS, empty()))

    private fun empty() = "{}"
}
