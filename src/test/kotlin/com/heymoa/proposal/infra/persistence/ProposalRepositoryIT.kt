package com.heymoa.proposal.infra.persistence

import com.heymoa.proposal.application.ProposalQueryDao
import com.heymoa.proposal.application.ProposalRepository
import com.heymoa.proposal.application.RelationEventQueryDao
import com.heymoa.proposal.application.RelationEventRepository
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.domain.Proposal
import com.heymoa.proposal.domain.ProposalChange
import com.heymoa.proposal.domain.ProposalCitation
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.RelationEvent
import com.heymoa.proposal.domain.RelationEventActor
import com.heymoa.proposal.domain.RelationEventDraft
import com.heymoa.proposal.domain.RelationEventType
import com.heymoa.proposal.domain.RelationOrigin
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TranscriptSegmentStore
import com.heymoa.transcription.domain.TranscriptSegment
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant

class ProposalRepositoryIT(
    private val proposalRepository: ProposalRepository,
    private val proposalQueryDao: ProposalQueryDao,
    private val relationEventRepository: RelationEventRepository,
    private val relationEventQueryDao: RelationEventQueryDao,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val fixtures: Fixtures,
    private val segments: TranscriptSegmentStore,
    transactionManager: PlatformTransactionManager,
) : AbstractIntegrationTest() {
    private val tx = TransactionTemplate(transactionManager)

    @Test
    fun `변경을 저장하면 시퀀스 식별자가 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val (noteId, runId) = noteAndRun()
        val unsaved = ProposalChange.create(noteId, runId, "{}")

        val first = proposalRepository.saveChange(unsaved)
        val second = proposalRepository.saveChange(ProposalChange.create(noteId, runId, "{}"))

        assertThat(unsaved.id).isNull()
        assertThat(requireNotNull(second.id)).isGreaterThan(requireNotNull(first.id))
        assertThat(proposalQueryDao.findChangesByIds(listOf(requireNotNull(first.id))).single().runId).isEqualTo(runId)
    }

    @Test
    fun `판을 저장하면 식별자가 채워지고 조회한 판은 저장한 값과 같다`() {
        val (noteId, runId) = noteAndRun()
        val change = proposalRepository.saveChange(ProposalChange.create(noteId, runId, "{}"))
        val proposalId = TSID.Factory.getTsid().toString()
        val first = Proposal.first(proposalId, requireNotNull(change.id), ProposalKind.DECISION, "결정", 3, """{"a":1}""")

        val saved = proposalRepository.saveProposal(first)

        assertThat(first.id).isNull()
        assertThat(saved.id).hasSize(13)
        val head = proposalQueryDao.findHeads(noteId).single()
        assertThat(head.key).isEqualTo(ProposalKey(proposalId, 1))
        assertThat(head.content).isEqualTo("결정")
        assertThat(head.originSequence).isEqualTo(3)
        assertThat(head.metadata).contains("\"a\"")
    }

    @Test
    fun `같은 판 줄 역할의 인용은 두 번 넣지 않는다`() {
        val (noteId, runId) = noteAndRun()
        val change = proposalRepository.saveChange(ProposalChange.create(noteId, runId, "{}"))
        val key = ProposalKey(TSID.Factory.getTsid().toString(), 1)
        proposalRepository.saveProposal(
            Proposal.first(key.proposalId, requireNotNull(change.id), ProposalKind.ISSUE, "이슈", 1, "{}"),
        )
        val sessionId = requireNotNull(fixtures.session(noteId).id)
        val segmentId = requireNotNull(segments.save(TranscriptSegment.create(sessionId, noteId, 1, "발화", 0, 1_000)).id)

        val citation = ProposalCitation.of(key, segmentId, CitationRole.SUPPORTS, requireNotNull(change.id), "{}")

        assertThat(proposalRepository.saveCitationIfAbsent(citation)).isTrue()
        assertThat(proposalRepository.saveCitationIfAbsent(citation)).isFalse()
    }

    @Test
    fun `관계 사건을 저장하면 식별자가 채워진 사건을 돌려주고 병합 출처가 있든 없든 그대로 되읽힌다`() {
        val (noteId, runId) = noteAndRun()
        val change = proposalRepository.saveChange(ProposalChange.create(noteId, runId, "{}"))
        val a = proposal(change, "가")
        val b = proposal(change, "나")
        val origin = RelationOrigin(ProposalKey("0HZX2K7M9Q4AA", 2), ProposalKey("0HZX2K7M9Q4AB", 3), "origin-kind")

        val saved = relationEventRepository.saveAll(
            listOf(
                RelationEvent.create(noteId, 1, "cycle", draft(a, b, null)),
                RelationEvent.create(noteId, 2, "cycle", draft(b, a, origin)),
            ),
        )

        assertThat(saved.map { it.id }).doesNotContainNull()
        val read = relationEventQueryDao.findAfter(noteId, 0, 10)
        assertThat(read.map { it.id }).containsExactlyElementsOf(saved.map { it.id })
        assertThat(read.map { it.origin }).containsExactly(null, origin)
        assertThat(read.map { it.source to it.target }).containsExactly(a to b, b to a)
    }

    // 도메인 모델은 영속 컨텍스트에 붙어 있지 않아, save 를 부르지 않으면 종결·발행이 어디에도 반영되지 않는다
    @Test
    fun `종결과 발행은 저장해야 반영된다`() {
        val (_, runId) = noteAndRun()
        tx.executeWithoutResult {
            val run = requireNotNull(runRepository.findByIdForUpdate(runId))
            run.complete(Instant.parse("2026-10-08T00:00:00.123456Z"), 1)
        }
        assertThat(requireNotNull(runRepository.findById(runId)).completedAt).isNull()

        val completed = tx.execute {
            val run = requireNotNull(runRepository.findByIdForUpdate(runId))
            run.complete(Instant.parse("2026-10-08T00:00:00.123456Z"), 1)
            runRepository.save(run)
        }!!
        assertThat(completed.completedAt).isEqualTo(Instant.parse("2026-10-08T00:00:00.123Z"))
        assertThat(completed.completionOrder).isEqualTo(1)

        tx.executeWithoutResult {
            val pending = runRepository.claimUnpublished(10).single { it.id == runId }
            pending.publish(Instant.parse("2026-10-08T00:00:01Z"))
            runRepository.save(pending)
        }
        assertThat(
            requireNotNull(runRepository.findById(runId)).publishedAt,
        ).isEqualTo(Instant.parse("2026-10-08T00:00:01Z"))
    }

    private fun proposal(change: ProposalChange, content: String): ProposalKey {
        val id = TSID.Factory.getTsid().toString()
        proposalRepository.saveProposal(
            Proposal.first(id, requireNotNull(change.id), ProposalKind.ISSUE, content, 1, "{}"),
        )
        return ProposalKey(id, 1)
    }

    private fun draft(source: ProposalKey, target: ProposalKey, origin: RelationOrigin?) = RelationEventDraft(
        RelationEventType.ASSERTED,
        RelationEventActor.AI,
        source,
        target,
        "depends_on",
        1,
        "의존",
        null,
        origin,
    )

    private fun noteAndRun(): Pair<String, String> {
        val noteId = requireNotNull(fixtures.note(fixtures.project(fixtures.workspace())).id)
        val runId = TSID.Factory.getTsid().toString()
        tx.executeWithoutResult {
            runRepository.saveIfAbsent(TranscriptAnalysisRun.start(runId, noteId, 1, 1, emptyList()))
        }
        return noteId to runId
    }
}
