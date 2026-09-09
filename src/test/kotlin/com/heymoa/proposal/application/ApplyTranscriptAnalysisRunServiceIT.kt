package com.heymoa.proposal.application

import com.fasterxml.jackson.databind.ObjectMapper
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.application.exception.TranscriptAnalysisRunNotFoundException
import com.heymoa.proposal.domain.CitationRole
import com.heymoa.proposal.domain.ProposalKey
import com.heymoa.proposal.domain.ProposalKind
import com.heymoa.proposal.domain.ProposalStatus
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import com.heymoa.proposal.domain.operation.AmendOperation
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CorrectOperation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.proposal.domain.operation.ProposalDraft
import com.heymoa.proposal.domain.operation.ProposalOperation
import com.heymoa.proposal.domain.operation.ReaffirmOperation
import com.heymoa.proposal.domain.operation.ResolveOperation
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ApplyTranscriptAnalysisRunServiceIT(
    private val applyService: ApplyTranscriptAnalysisRunService,
    private val getRunService: GetTranscriptAnalysisRunService,
    private val getChangesService: GetProposalChangesService,
    private val proposalQueryDao: ProposalQueryDao,
    private val fixtures: Fixtures,
    private val sessionRepository: TranscriptionSessionJpaRepository,
    private val segmentRepository: TranscriptSegmentJpaRepository,
    private val objectMapper: ObjectMapper,
    private val noteRepository: NoteRepository,
    private val runRepository: TranscriptAnalysisRunRepository,
    private val transactionManager: PlatformTransactionManager,
    private val applyHandler: ApplyTranscriptAnalysisRunHandler,
) : AbstractIntegrationTest() {
    @Test
    fun `성공과 거절의 실제 종결 순서를 보존하고 재전달로 바꾸지 않습니다`() {
        val (noteId) = note()
        val first = command(noteId, "order-first", 1, 1)
        val rejected = command(noteId, "order-rejected", 1, 99)
        val last = command(noteId, "order-last", 1, 1)
        applyService(first)
        assertThatThrownBy { applyService(rejected) }.isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
        applyService(last)
        applyService(first)
        assertThat(runRepository.findById(first.runId)?.completionOrder).isEqualTo(1L)
        assertThat(runRepository.findById(rejected.runId)?.completionOrder).isEqualTo(2L)
        assertThat(runRepository.findById(last.runId)?.completionOrder).isEqualTo(3L)
    }

    @Test
    fun `동시 종결도 서로 다른 회의별 순서를 갖습니다`() {
        val (noteId) = note()
        val commands = listOf(command(noteId, "concurrent-a", 1, 1), command(noteId, "concurrent-b", 1, 1))
        val pool = Executors.newFixedThreadPool(2)
        try {
            commands.map { command -> pool.submit { applyService(command) } }.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            pool.shutdown()
        }
        assertThat(commands.map { runRepository.findById(it.runId)?.completionOrder })
            .containsExactlyInAnyOrder(1L, 2L)
    }

    @Test
    fun `롤백된 반영은 종결 순서도 남기지 않습니다`() {
        val (noteId) = note()
        val command = command(noteId, "order-rollback", 1, 1)
        TransactionTemplate(transactionManager).executeWithoutResult {
            runRepository.saveIfAbsent(TranscriptAnalysisRun.start(command.runId, noteId, 1, 1, emptyList()))
        }
        assertThatThrownBy {
            TransactionTemplate(transactionManager).executeWithoutResult {
                applyHandler(command)
                error("종결 저장 실패 주입")
            }
        }.isInstanceOf(IllegalStateException::class.java)
        val old = requireNotNull(runRepository.findById(command.runId))
        assertThat(old.completedAt).isNull()
        assertThat(old.completionOrder).isNull()
        applyService(command)
        assertThat(runRepository.findById(command.runId)?.completionOrder).isEqualTo(1L)
    }

    @Test
    fun `같은 runId 가 동시에 두 번 오면 한 번만 적용되고 둘 다 같은 결과를 받는다`() {
        val (noteId, segments) = note()
        val command =
            command(
                noteId,
                "run-race",
                1,
                1,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
            )
        val executor = Executors.newFixedThreadPool(2)
        val results = try {
            listOf(
                executor.submit(
                    Callable {
                        applyService(command)
                    },
                ),
                executor.submit(Callable { applyService(command) }),
            ).map { it.get() }
        } finally {
            executor.shutdown()
        }
        assertThat(results[0]).isEqualTo(results[1])
        assertThat(proposalQueryDao.findOpenHeads(noteId)).hasSize(1)
    }

    @Test
    fun `delta 와 drop 을 합쳐 상한을 넘으면 거절한다`() {
        val (noteId, segments) = note()
        val deltas = (1..8).map {
            delta(
                CreateOperation,
                kind = ProposalKind.ISSUE,
                content = "이슈 $it",
                citations = supports(segments[0]),
            )
        }
        assertThatThrownBy { applyService(command(noteId, "run-many", 1, 1, *deltas.toTypedArray())) }
            .hasMessage(TranscriptAnalysisRejectReason.DELTA_COUNT_EXCEEDED.name)
    }

    @Test
    fun `명제가 달린 노트도 지울 수 있고 원장과 run 이 함께 사라진다`() {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "run-del",
                1,
                1,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
            ),
        )
        assertThat(runRepository.findById(TestTsid.of("run-del"))).isNotNull

        noteRepository.delete(checkNotNull(noteRepository.findById(noteId)))

        assertThat(proposalQueryDao.findHeads(noteId)).isEmpty()
        assertThat(runRepository.findById(TestTsid.of("run-del"))).isNull()
    }

    @Test
    fun `여섯 연산이 원장에 변경·판·인용으로 남고 같은 runId 재전송은 같은 결과를 돌려준다`() {
        val (noteId, segments) = note()
        val metadata = """{"confidence":0.9}"""

        val first = applyService(
            command(
                noteId,
                "run-1",
                1,
                2,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "출시일 확정",
                    citations = supports(segments[0]),
                ),
                delta(
                    CreateOperation,
                    kind = ProposalKind.QUESTION,
                    content = "예산은?",
                    citations = supports(segments[1]),
                ),
            ),
        )
        assertThat(first.status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
        assertThat(first.appliedOperationCount).isEqualTo(2)
        val heads = proposalQueryDao.findOpenHeads(noteId).associateBy { it.kind }
        val decision = heads.getValue(ProposalKind.DECISION)
        val question = heads.getValue(ProposalKind.QUESTION)

        val second = applyService(
            command(
                noteId,
                "run-2",
                3,
                4,
                delta(
                    AmendOperation,
                    target = decision.key,
                    content = "출시일을 5월로 확정",
                    citations = supports(segments[2]),
                    metadata = metadata,
                ),
                delta(
                    ResolveOperation,
                    target = question.key,
                    results = listOf(
                        ProposalDraft(ProposalKind.INSIGHT, "예산 3억", supports(segments[3]), metadata),
                    ),
                ),
            ),
        )
        assertThat(second.status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
        assertThat(second.appliedSemanticUnitCount).isEqualTo(2)
        assertThat(
            second.proposalIds,
        ).containsExactly(
            decision.key.proposalId,
            question.key.proposalId,
            heads2(noteId).getValue(ProposalKind.INSIGHT).key.proposalId,
        )
        val amended = heads2(noteId).getValue(ProposalKind.DECISION)
        assertThat(amended.key).isEqualTo(decision.key.next())
        assertThat(objectMapper.readTree(amended.metadata)).isEqualTo(objectMapper.readTree(metadata))
        assertThat(heads2(noteId)).doesNotContainKey(ProposalKind.QUESTION)

        val reaffirmed = applyService(
            command(
                noteId,
                "run-3",
                5,
                5,
                delta(ReaffirmOperation, target = amended.key, citations = supports(segments[4])),
            ),
        )
        assertThat(reaffirmed.appliedOperationCount).isEqualTo(1)
        assertThat(
            applyService(
                command(
                    noteId,
                    "run-3",
                    5,
                    5,
                    delta(ReaffirmOperation, target = amended.key, citations = supports(segments[4])),
                ),
            ),
        )
            .isEqualTo(reaffirmed)
        assertThat(getRunService(noteId, TestTsid.of("run-2"))).isEqualTo(second)

        assertThatThrownBy {
            applyService(
                command(
                    noteId,
                    "run-closed",
                    5,
                    5,
                    delta(
                        AmendOperation,
                        target = question.key.next(),
                        content = "닫힌 질문",
                        citations = supports(segments[4]),
                    ),
                ),
            )
        }.hasMessage(TranscriptAnalysisRejectReason.TARGET_NOT_OPEN.name)
    }

    @Test
    fun `순서가 뒤집힌 구간은 run 을 만들기 전에 거절한다`() {
        val (noteId, segments) = note()
        assertThatThrownBy {
            applyService(
                command(
                    noteId,
                    "run-rev",
                    2,
                    1,
                    delta(
                        CreateOperation,
                        kind = ProposalKind.ISSUE,
                        content = "x",
                        citations = supports(segments[0]),
                    ),
                ),
            )
        }.hasMessage(TranscriptAnalysisRejectReason.SEQUENCE_RANGE_INVALID.name)
        assertThatThrownBy { getRunService(noteId, TestTsid.of("run-rev")) }
            .isInstanceOf(TranscriptAnalysisRunNotFoundException::class.java)
        assertThatThrownBy {
            applyService(
                command(
                    noteId,
                    "run-beyond",
                    5,
                    6,
                    delta(
                        CreateOperation,
                        kind = ProposalKind.ISSUE,
                        content = "x",
                        citations = supports(segments[4]),
                    ),
                ),
            )
        }.hasMessage(TranscriptAnalysisRejectReason.SEQUENCE_RANGE_INVALID.name)
    }

    @Test
    fun `거절된 run 은 사유를 남기고 재전송은 같은 사유로 거절되며 조회는 사유를 돌려준다`() {
        val (noteId, segments) = note()
        val command = command(
            noteId,
            "run-x",
            1,
            1,
            delta(
                AmendOperation,
                target = ProposalKey(TestTsid.of("nope"), 1),
                content = "없는 대상",
                citations = supports(segments[0]),
            ),
            drops = listOf(TranscriptAnalysisDropReason.SCHEMA_INVALID),
        )
        assertThatThrownBy { applyService(command) }
            .isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
            .hasMessage(TranscriptAnalysisRejectReason.TARGET_UNKNOWN.name)
        assertThatThrownBy { applyService(command) }.hasMessage(TranscriptAnalysisRejectReason.TARGET_UNKNOWN.name)
        val rejected = getRunService(noteId, TestTsid.of("run-x"))
        assertThat(rejected.status).isEqualTo(TranscriptAnalysisRunStatus.REJECTED_INVALID)
        assertThat(rejected.rejectionReason).isEqualTo(TranscriptAnalysisRejectReason.TARGET_UNKNOWN.name)
        assertThat(rejected.appliedAt).isNull()
        assertThat(proposalQueryDao.findOpenHeads(noteId)).isEmpty()
    }

    @Test
    fun `배치 밖 줄을 SUPPORTS 로 인용하면 거절하고 REFERENCES 는 앞 줄을 허용한다`() {
        val (noteId, segments) = note()
        assertThatThrownBy {
            applyService(
                command(
                    noteId,
                    "run-a",
                    2,
                    2,
                    delta(
                        CreateOperation,
                        kind = ProposalKind.ISSUE,
                        content = "x",
                        citations = supports(segments[0]),
                    ),
                ),
            )
        }.hasMessage(TranscriptAnalysisRejectReason.CITATION_SEQUENCE_OUT_OF_BATCH.name)
        val applied = applyService(
            command(
                noteId,
                "run-b",
                2,
                2,
                delta(
                    CreateOperation,
                    kind = ProposalKind.ISSUE,
                    content = "x",
                    citations = supports(segments[1]) + Citation(segments[0], CitationRole.REFERENCES, empty()),
                ),
            ),
        )
        assertThat(applied.status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
    }

    @Test
    fun `role 조합이 표와 어긋나도 거절하지 않고 원장에 남아 피드로 돌아온다`() {
        val (noteId, segments) = note()
        val first = applyService(
            command(
                noteId,
                "run-loose-1",
                1,
                2,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = listOf(Citation(segments[0], CitationRole.CONDITIONS, empty())),
                ),
                delta(CreateOperation, kind = ProposalKind.ISSUE, content = "인용 없음"),
                delta(
                    CreateOperation,
                    kind = ProposalKind.QUESTION,
                    content = "질문?",
                    citations = supports(segments[1]),
                ),
            ),
        )
        assertThat(first.status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
        val heads = heads2(noteId)

        val second = applyService(
            command(
                noteId,
                "run-loose-2",
                3,
                4,
                delta(
                    CorrectOperation,
                    target = heads.getValue(ProposalKind.DECISION).key,
                    content = "정정",
                    citations = listOf(Citation(segments[2], CitationRole.REFUTES, empty())),
                ),
                delta(
                    AmendOperation,
                    target = heads.getValue(ProposalKind.ISSUE).key,
                    content = "인용 없음",
                    citations = supports(segments[3]),
                ),
                delta(
                    ResolveOperation,
                    target = heads.getValue(ProposalKind.QUESTION).key,
                    results = listOf(ProposalDraft(ProposalKind.QUESTION, "되묻기?", emptyList(), empty())),
                ),
            ),
        )
        assertThat(second.status).isEqualTo(TranscriptAnalysisRunStatus.APPLIED)
        assertThat(second.appliedOperationCount).isEqualTo(3)

        val changes = getChangesService(noteId, null, 10)
        assertThat(changes.map { it.operation })
            .containsExactly("CREATE", "CREATE", "CREATE", "CORRECT", "AMEND", "RESOLVE")
        val corrected = changes.single { it.operation == "CORRECT" }.revisions.single()
        assertThat(corrected.citations.map { it.role }).containsExactly(CitationRole.REFUTES)
        assertThat(changes.single { it.operation == "AMEND" }.revisions.single().content).isEqualTo("인용 없음")
        assertThat(changes.single { it.operation == "RESOLVE" }.revisions.map { it.kind })
            .containsExactly(ProposalKind.QUESTION, ProposalKind.QUESTION)
    }

    @Test
    fun `명제가 태어난 sequence 는 배치 안 인용의 최소이고 인용이 없으면 배치 시작이다`() {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "run-origin",
                3,
                4,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "배치 앞을 참고한 결정",
                    citations = listOf(
                        Citation(segments[0], CitationRole.REFERENCES, empty()),
                        Citation(segments[3], CitationRole.SUPPORTS, empty()),
                        Citation(segments[2], CitationRole.CONDITIONS, empty()),
                    ),
                ),
                delta(CreateOperation, kind = ProposalKind.ISSUE, content = "인용 없는 이슈"),
            ),
        )
        val heads = heads2(noteId)
        assertThat(heads.getValue(ProposalKind.DECISION).originSequence).isEqualTo(3)
        assertThat(heads.getValue(ProposalKind.ISSUE).originSequence).isEqualTo(3)
    }

    @Test
    fun `RESOLVE 대상이 QUESTION 이 아니면 거절한다`() {
        val (noteId, segments) = note()
        applyService(
            command(
                noteId,
                "run-q-1",
                1,
                1,
                delta(
                    CreateOperation,
                    kind = ProposalKind.DECISION,
                    content = "결정",
                    citations = supports(segments[0]),
                ),
            ),
        )
        val decision = heads2(noteId).getValue(ProposalKind.DECISION)
        assertThatThrownBy {
            applyService(
                command(
                    noteId,
                    "run-q-2",
                    2,
                    2,
                    delta(
                        ResolveOperation,
                        target = decision.key,
                        results = listOf(
                            ProposalDraft(ProposalKind.INSIGHT, "답", supports(segments[1]), empty()),
                        ),
                    ),
                ),
            )
        }.hasMessage(TranscriptAnalysisRejectReason.TARGET_NOT_QUESTION.name)
    }

    private fun note(): Pair<String, List<String>> {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val session = sessionRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.now().plusSeconds(60)).also {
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

    private fun heads2(noteId: String) = proposalQueryDao.findOpenHeads(noteId).associateBy { it.kind }

    private fun command(
        noteId: String,
        runId: String,
        from: Long,
        to: Long,
        vararg deltas: ProposalDelta,
        drops: List<TranscriptAnalysisDropReason> = emptyList(),
    ) = ApplyTranscriptAnalysisRunCommand(noteId, TestTsid.of(runId), from, to, deltas.toList(), drops)

    private fun delta(
        operation: ProposalOperation,
        target: ProposalKey? = null,
        kind: ProposalKind? = null,
        content: String? = null,
        results: List<ProposalDraft> = emptyList(),
        citations: List<Citation> = emptyList(),
        metadata: String = empty(),
    ) = ProposalDelta(operation, target, kind, content, results, citations, empty(), metadata)

    private fun supports(segmentId: String) = listOf(Citation(segmentId, CitationRole.SUPPORTS, empty()))

    private fun empty() = "{}"
}
