package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.AnalysisJobNotFoundException
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.domain.MeetingItemKind
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemEvidenceJpaRepository
import com.heymoa.analysis.infra.persistence.MeetingItemJpaRepository
import com.heymoa.analysis.presentation.api.dto.AnalysisErrorPayload
import com.heymoa.analysis.presentation.api.dto.AnalysisFailedCallback
import com.heymoa.analysis.presentation.api.dto.AnalysisSectionPayload
import com.heymoa.analysis.presentation.api.dto.AnalysisSucceededCallback
import com.heymoa.analysis.presentation.api.dto.CandidateRevisionReferencePayload
import com.heymoa.analysis.presentation.api.dto.MeetingItemPayload
import com.heymoa.proposal.application.dto.AnalysisCandidateLedger
import com.heymoa.proposal.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

class PersistAnalysisResultServiceIT(
    private val persist: PersistAnalysisResultService,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val meetingItemJpaRepository: MeetingItemJpaRepository,
    private val meetingItemEvidenceJpaRepository: MeetingItemEvidenceJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
    private val candidateLedgerRepository: AnalysisCandidateLedgerSnapshotRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private fun service(id: String, request: com.heymoa.analysis.presentation.api.dto.AnalysisCallbackRequest) =
        persist(id, request.toCommand())

    @Test
    fun `SUCCEEDED callback의 항목과 근거를 저장하고 상태를 전이한다`() {
        val job = savePendingJob()
        val segmentIds = saveSegments(job.noteId, 2)

        service(
            requireNotNull(job.id),
            succeeded(
                MeetingItemKind.OVERVIEW to listOf(MeetingItemPayload("결제 실패율이 올랐다", segmentIds)),
                MeetingItemKind.ACTION_ITEM to listOf(MeetingItemPayload("원인을 좁힌다", emptyList())),
            ),
        )

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
        val items = meetingItemJpaRepository.findAll()
        assertThat(items).hasSize(2)
        assertThat(items.map { it.kind })
            .containsExactlyInAnyOrder(MeetingItemKind.OVERVIEW, MeetingItemKind.ACTION_ITEM)
        assertThat(meetingItemEvidenceJpaRepository.findAll().map { it.transcriptSegmentId })
            .containsExactlyInAnyOrderElementsOf(segmentIds)
    }

    @Test
    fun `근거가 넷이면 앞 셋만 저장한다`() {
        val job = savePendingJob()
        val segmentIds = saveSegments(job.noteId, 4)

        service(requireNotNull(job.id), succeeded(MeetingItemKind.DECISION to listOf(item(segmentIds))))

        assertThat(meetingItemEvidenceJpaRepository.findAll().map { it.transcriptSegmentId })
            .containsExactlyInAnyOrderElementsOf(segmentIds.take(3))
        assertThat(meetingItemEvidenceJpaRepository.findAll().map { it.position }).containsExactlyInAnyOrder(0, 1, 2)
    }

    @Test
    fun `다른 노트의 세그먼트를 가리키는 근거는 버리고 나머지는 저장한다`() {
        val job = savePendingJob()
        val own = saveSegments(job.noteId, 1)
        // FK는 이 세그먼트가 존재하는지만 보므로 통과한다. 소속 대조가 없으면 그대로 들어간다.
        val foreign = saveSegments(requireNotNull(fixtures.noteOnly().id), 1)

        service(requireNotNull(job.id), succeeded(MeetingItemKind.OVERVIEW to listOf(item(foreign + own))))

        assertThat(meetingItemEvidenceJpaRepository.findAll().map { it.transcriptSegmentId })
            .containsExactly(own.single())
    }

    /**
     * 계약은 `content`를 문자열로만 받는데 도메인은 blank를 막는다. 그대로 넘기면 500이 나고
     * 트랜잭션이 롤백되어 **항목 하나 때문에 분석 하나가 통째로 유실된다.**
     */
    @Test
    fun `본문이 빈 항목은 버리고 나머지는 저장한다`() {
        val job = savePendingJob()

        service(
            requireNotNull(job.id),
            succeeded(
                MeetingItemKind.OVERVIEW to listOf(
                    item(emptyList(), content = "   "),
                    item(emptyList(), content = "결제 실패율이 올랐다"),
                ),
            ),
        )

        assertThat(meetingItemJpaRepository.findAll().map { it.content })
            .containsExactly("결제 실패율이 올랐다")
    }

    @Test
    fun `존재하지 않는 세그먼트를 가리키는 근거도 버린다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), succeeded(MeetingItemKind.OVERVIEW to listOf(item(listOf("0000000000000")))))

        assertThat(meetingItemJpaRepository.findAll()).hasSize(1)
        assertThat(meetingItemEvidenceJpaRepository.findAll()).isEmpty()
    }

    /**
     * 워치독 재디스패치에 heymoa-ai가 보관분을 그대로 재발신하는 **설계된 경로**다.
     * 가드가 없으면 두 번째 INSERT가 `UNIQUE (analysis_id, kind, position)`에 부딪혀 500이 나고,
     * ai는 그것을 실패로 보고 삼키므로 잡은 SUCCEEDED인데 항목만 반쪽이 된다.
     */
    @Test
    fun `같은 SUCCEEDED callback이 두 번 와도 항목이 중복되지 않고 예외도 나지 않는다`() {
        val job = savePendingJob()
        val segmentIds = saveSegments(job.noteId, 1)
        val callback = succeeded(MeetingItemKind.OVERVIEW to listOf(MeetingItemPayload("첫 결과", segmentIds)))
        service(requireNotNull(job.id), callback)

        assertThatCode { service(requireNotNull(job.id), callback) }.doesNotThrowAnyException()

        assertThat(meetingItemJpaRepository.findAll().map { it.content }).containsExactly("첫 결과")
        assertThat(meetingItemEvidenceJpaRepository.findAll()).hasSize(1)
    }

    @Test
    fun `sourceCandidates는 최초 request snapshot의 exact pair만 원장 순서로 저장한다`() {
        val job = savePendingJob()
        val analysisId = requireNotNull(job.id)
        candidateLedgerRepository.saveFirstAndGet(
            analysisId,
            AnalysisCandidateLedger(
                "a".repeat(64),
                listOf(candidate("0K9GVJT2C4Q2B", 2), candidate("0K9GVJT2C4Q2A", 7)),
            ),
        )

        val callback = succeeded(
            MeetingItemKind.OVERVIEW to listOf(
                MeetingItemPayload(
                    content = "원장으로 확인한 요약",
                    sourceCandidates = listOf(
                        CandidateRevisionReferencePayload("0K9GVJT2C4Q2A", 7),
                        CandidateRevisionReferencePayload("0K9GVJT2C4Q2B", 2),
                        CandidateRevisionReferencePayload("0K9GVJT2C4Q2A", 7),
                        CandidateRevisionReferencePayload("0K9GVJT2C4Q2B", 3),
                        CandidateRevisionReferencePayload("0K9GVJT2C4Q2C", 1),
                    ),
                ),
            ),
        )
        service(
            analysisId,
            callback,
        )
        service(analysisId, callback)

        assertThat(
            jdbcTemplate.queryForList(
                """SELECT candidate_id, candidate_revision, position
                     FROM meeting_item_source_candidates ORDER BY position""",
            ),
        ).containsExactly(
            mapOf("candidate_id" to "0K9GVJT2C4Q2B", "candidate_revision" to 2L, "position" to 0),
            mapOf("candidate_id" to "0K9GVJT2C4Q2A", "candidate_revision" to 7L, "position" to 1),
        )
        assertThat(analysisJobJpaRepository.findById(analysisId).orElseThrow().status)
            .isEqualTo(AnalysisJobStatus.SUCCEEDED)
    }

    @Test
    fun `sourceCandidates가 모두 snapshot과 불일치해도 요약은 성공하고 출처는 비어 있다`() {
        val job = savePendingJob()
        val analysisId = requireNotNull(job.id)
        candidateLedgerRepository.saveFirstAndGet(
            analysisId,
            AnalysisCandidateLedger("a".repeat(64), listOf(candidate("0K9GVJT2C4Q2A", 7))),
        )

        service(
            analysisId,
            succeeded(
                MeetingItemKind.OVERVIEW to listOf(
                    MeetingItemPayload(
                        content = "전사 정본 요약",
                        sourceCandidates = listOf(
                            CandidateRevisionReferencePayload("0K9GVJT2C4Q2A", 8),
                            CandidateRevisionReferencePayload("0K9GVJT2C4Q2B", 1),
                        ),
                    ),
                ),
            ),
        )

        assertThat(meetingItemJpaRepository.findAll().map { it.content }).containsExactly("전사 정본 요약")
        assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM meeting_item_source_candidates", Long::class.java))
            .isZero()
        assertThat(analysisJobJpaRepository.findById(analysisId).orElseThrow().status)
            .isEqualTo(AnalysisJobStatus.SUCCEEDED)
    }

    @Test
    fun `중복 callback의 항목이 달라져도 첫 결과를 유지한다`() {
        val job = savePendingJob()
        service(requireNotNull(job.id), succeeded(MeetingItemKind.OVERVIEW to listOf(item(emptyList(), "첫 결과"))))

        service(requireNotNull(job.id), succeeded(MeetingItemKind.OVERVIEW to listOf(item(emptyList(), "두번째"))))

        assertThat(meetingItemJpaRepository.findAll().map { it.content }).containsExactly("첫 결과")
    }

    @Test
    fun `FAILED callback을 저장하고 상태를 전이한다`() {
        val job = savePendingJob()

        service(requireNotNull(job.id), AnalysisFailedCallback(AnalysisErrorPayload("TIMEOUT", "시간 초과")))

        val saved = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(saved.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(saved.errorCode).isEqualTo("TIMEOUT")
        assertThat(saved.errorMessage).isEqualTo("시간 초과")
    }

    @Test
    fun `존재하지 않는 잡이면 예외를 던진다`() {
        assertThatThrownBy {
            service("0000000000000", succeeded(MeetingItemKind.OVERVIEW to listOf(item(emptyList()))))
        }.isInstanceOf(AnalysisJobNotFoundException::class.java)
    }

    private fun succeeded(
        vararg sections: Pair<MeetingItemKind, List<MeetingItemPayload>>,
    ): AnalysisSucceededCallback = AnalysisSucceededCallback(
        sections.map { (kind, items) -> AnalysisSectionPayload(kind, items) },
    )

    private fun item(evidence: List<String>, content: String = "항목") = MeetingItemPayload(content, evidence)

    private fun candidate(candidateId: String, revision: Long) = AnalysisCandidateLedgerEntry(
        candidateId = candidateId,
        revision = revision,
        kind = ProposalKind.DECISION,
        status = ProposalStatus.OPEN,
        closeReason = null,
        content = "후보 $candidateId",
        evidenceLinks = emptyList(),
        createdSequence = 1,
        lastEvidenceSequence = 1,
        aiSemanticRevisionCount = 0,
    )

    private fun savePendingJob(): AnalysisJob =
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(requireNotNull(fixtures.noteOnly().id)))

    private fun saveSegments(noteId: String, count: Int): List<String> {
        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.parse("2026-08-01T00:00:00Z")),
        )
        return (1..count).map {
            requireNotNull(
                transcriptSegmentJpaRepository.saveAndFlush(
                    TranscriptSegment.create(
                        requireNotNull(session.id),
                        session.noteId,
                        it.toLong(),
                        "발화 $it",
                        0,
                        1_000,
                    ),
                ).id,
            )
        }
    }
}
