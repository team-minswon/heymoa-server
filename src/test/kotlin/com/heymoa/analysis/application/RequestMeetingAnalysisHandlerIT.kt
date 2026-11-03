package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAnalysisRequestConflictException
import com.heymoa.analysis.domain.MeetingAnalysisConflictReason
import com.heymoa.analysis.domain.MeetingAnalysisRequest
import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.note.application.NoteRepository
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.RejectAbandonedTranscriptAnalysisRunsService
import com.heymoa.proposal.application.RejectTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.StartTranscriptAnalysisRunHandler
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisDropReason
import com.heymoa.proposal.domain.TranscriptAnalysisRejectReason
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.operation.Citation
import com.heymoa.proposal.domain.operation.CreateOperation
import com.heymoa.proposal.domain.operation.ProposalDelta
import com.heymoa.shared.domain.CitationRole
import com.heymoa.shared.domain.MeetingAnalysisFlowStatus
import com.heymoa.shared.domain.MeetingAnalysisRegion
import com.heymoa.shared.domain.MeetingAnalysisRegionState
import com.heymoa.shared.domain.ProposalKind
import com.heymoa.shared.domain.TranscriptAnalysisRunStatus
import com.heymoa.shared.domain.TranscriptionSessionEndReason
import com.heymoa.shared.infra.AnalysisProperties
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.concurrent.awaitLockWaiters
import com.heymoa.support.concurrent.backendPid
import com.heymoa.support.concurrent.commitBehind
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.support.fixture.OutboxEventStore
import com.heymoa.support.fixture.TranscriptionSessionStore
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class RequestMeetingAnalysisHandlerIT(
    private val handler: RequestMeetingAnalysisHandler,
    private val requests: MeetingAnalysisRequestRepository,
    private val notes: NoteRepository,
    private val segments: TranscriptSegmentRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val fixtures: Fixtures,
    private val sessions: TranscriptionSessionStore,
    private val diarizations: DiarizationJobRepository,
    private val sources: MeetingAnalysisSourceQueryDao,
    private val outboxEvents: OutboxEventStore,
    private val flows: ReadMeetingAnalysisFlowHandler,
    private val members: WorkspaceMemberRepository,
    private val startRun: StartTranscriptAnalysisRunHandler,
    private val rejectRun: RejectTranscriptAnalysisRunHandler,
    private val runs: TranscriptAnalysisRunRepository,
    private val analysisProperties: AnalysisProperties,
    private val transactionManager: PlatformTransactionManager,
    private val jdbc: JdbcTemplate,
    private val getFlow: GetMeetingAnalysisFlowService,
    private val checkInput: CheckMeetingAnalysisInputHandler,
) : AbstractIntegrationTest() {
    @Test
    fun `한 번도 연결하지 않은 READY 세션을 종료해도 분석을 이분간 기다리지 않는다`() {
        val f = endedMeeting()
        val ready = fixtures.session(f.noteId)
        ready.interrupt(TranscriptionSessionEndReason.MEETING_ENDED, Instant.now())
        sessions.saveAndFlush(ready)

        assertThat(handler.request(f.noteId)).isNotNull()
    }

    @Test
    fun `회의 시작자로 요청 행을 보관하고 같은 트랜잭션에 발행 이벤트를 남기며 ai 를 직접 부르지 않는다`() {
        val f = endedMeeting()

        val requestId = requireNotNull(handler.request(f.noteId))

        val stored = requireNotNull(requests.findById(requestId))
        assertThat(stored.requestedBy).isEqualTo(f.userId)
        assertThat(stored.runId).isNull()
        val event = outboxEvents.findAll().single()
        assertThat(event.eventType).isEqualTo("MEETING_ANALYSIS_REQUESTED")
        assertThat(event.aggregateId).isEqualTo(requestId)
        // 본문(전사)은 큐에 안 싣는다. ai 가 요청 ID 로 되받아 간다
        assertThat(event.payload.keys).containsExactlyInAnyOrder("requestId", "noteId", "requestedAt")
        assertThat(event.payload["requestId"]).isEqualTo(requestId)
        assertThat(event.payload["noteId"]).isEqualTo(f.noteId)
        // ai 는 오프셋 없는 시각을 거절한다. DB jsonb 를 거쳐 나온 값도 오프셋을 달고 있어야 한다
        val requestedAt = event.payload["requestedAt"] as String
        assertThat(requestedAt).matches(".+(Z|[+-]\\d{2}:\\d{2})$")
        assertThat(Instant.parse(requestedAt)).isBeforeOrEqualTo(Instant.now())
        assertThat(MockServers.ai.takeRequest(200, TimeUnit.MILLISECONDS)).isNull()
    }

    @Test
    fun `요청 행이 이미 있으면 자동 요청하지 않는다`() {
        val f = endedMeeting()
        val completed = fixtures.meetingAnalysis(f.note, f.userId)

        assertThat(handler.request(f.noteId)).isNull()

        assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(completed.id)
    }

    @Test
    fun `자동 계기 둘이 동시에 와도 요청 행은 하나만 보관한다`() {
        val f = endedMeeting()
        val barrier = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val results = (1..2).map {
                executor.submit<String?> {
                    barrier.await(5, TimeUnit.SECONDS)
                    handler.request(f.noteId)
                }
            }.map { it.get(15, TimeUnit.SECONDS) }

            assertThat(results.filterNotNull()).hasSize(1)
            assertThat(requests.findLatestByNoteId(f.noteId)?.id).isEqualTo(results.filterNotNull().single())
            assertThat(outboxEvents.findAll().map { it.aggregateId }).containsExactly(results.filterNotNull().single())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `종료 경계까지 발화가 반영되기 전에는 요청하지 않고 반영되면 요청한다`() {
        val f = endedMeeting()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))

        assertThat(handler.request(f.noteId)).isNull()

        val runId = TSID.Factory.getTsid().toString()
        apply(ApplyTranscriptAnalysisRunCommand(f.noteId, runId, 1, 1, emptyList(), emptyList()))
        assertThat(handler.request(f.noteId)).isNotNull()
    }

    @Test
    fun `종료 경계까지 발화가 반영되기 전에는 흐름이 요청 전이 아니고 수동 재요청도 요청 행을 만들지 않는다`() {
        val f = endedMeeting()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))

        assertThat(flows(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
        assertThatThrownBy { handler.requestNowRetryable(f.userId, f.noteId) }
            .isInstanceOfSatisfying(MeetingAnalysisRequestConflictException::class.java) {
                assertThat(it.reasons).containsExactly(MeetingAnalysisConflictReason.INPUT_NOT_READY)
            }
        assertThat(requests.findLatestByNoteId(f.noteId)).isNull()
        assertThat(outboxEvents.findAll()).isEmpty()

        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                emptyList(),
                emptyList(),
            ),
        )
        // 준비되면 요청 전이고, 자동 요청이 실제로 요청 A 를 보관한다
        assertThat(flows(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        val requestId = requireNotNull(handler.request(f.noteId))
        assertThat(requests.findById(requestId)?.requestedRegions).contains(MeetingAnalysisRegion.SUMMARY)
    }

    /**
     * 접수 커밋 뒤 서버가 죽은 run 은 IN_PROGRESS 로 남고, heymoa-ai 는 그 run 이 도는 동안 같은 구간을 다시 내지 않는다. 상한 뒤 거절로
     * 닫으면 늦은 apply 는 거절되고, ai 가 새 run 으로 낸 반영이 종결되면 자동 요청이 보관된다.
     */
    @Test
    fun `접수만 되고 종결되지 않은 run 을 상한 뒤 거절로 닫으면 새 반영으로 분석을 요청한다`() {
        val f = endedMeeting()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))
        val orphan = TSID.Factory.getTsid().toString()
        startRun(ApplyTranscriptAnalysisRunCommand(f.noteId, orphan, 1, 1, emptyList(), emptyList()))
        assertThat(flows(f.noteId)).isEqualTo(MeetingAnalysisFlowStatus.DIARIZING)
        assertThat(handler.request(f.noteId)).isNull()

        // 정각 경계는 RejectAbandonedTranscriptAnalysisRunsServiceIT 가 본다
        assertThat(
            rejectAbandonedAt(Instant.now().plus(analysisProperties.requestTimeout).plusSeconds(60)),
        ).isEqualTo(1)

        val closed = requireNotNull(runs.findById(orphan))
        assertThat(closed.completed).isTrue()
        assertThat(closed.rejectionReason).isEqualTo(TranscriptAnalysisRejectReason.RUN_ABANDONED.name)
        assertThatThrownBy {
            apply(ApplyTranscriptAnalysisRunCommand(f.noteId, orphan, 1, 1, emptyList(), emptyList()))
        }.isInstanceOfSatisfying(TranscriptAnalysisApplyInvalidException::class.java) {
            assertThat(it.reason).isEqualTo(TranscriptAnalysisRejectReason.RUN_ABANDONED.name)
        }
        // 거절된 구간은 뒤의 반영이 다시 덮기 전까지 준비 전이다(heymoa-ai 와 같은 규칙)
        assertThat(handler.request(f.noteId)).isNull()

        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                emptyList(),
                emptyList(),
            ),
        )
        assertThat(requireNotNull(handler.request(f.noteId)).let(requests::findById)?.requestedBy).isEqualTo(f.userId)
    }

    /** 종결 순서상 거절보다 앞선 반영이 같은 구간을 덮었어도 heymoa-ai 는 그 거절을 복구된 것으로 보지 않는다. */
    @Test
    fun `거절된 반영보다 먼저 종결된 반영만 그 구간을 덮으면 요청하지 않는다`() {
        val f = endedMeeting()
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))
        val orphan = TSID.Factory.getTsid().toString()
        startRun(ApplyTranscriptAnalysisRunCommand(f.noteId, orphan, 1, 1, emptyList(), emptyList()))
        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                emptyList(),
                emptyList(),
            ),
        )
        assertThat(
            rejectAbandonedAt(Instant.now().plus(analysisProperties.requestTimeout).plusSeconds(60)),
        ).isEqualTo(1)

        assertThat(handler.request(f.noteId)).isNull()
        assertThat(requests.findLatestByNoteId(f.noteId)).isNull()
    }

    /**
     * 밖의 준비 검사를 지난 뒤 잠그기 전에 새 반영이 접수될 수 있다. 노트를 잠근 트랜잭션이 run 을 넣고 커밋할 때까지 자동 요청을
     * 줄 세운다. 보관은 잠금 안에서 다시 본 판정을 따라야 한다.
     */
    @Test
    fun `준비 검사 뒤 잠그기 전에 반영이 접수되면 자동 요청은 도는 반영을 본문에 굳히지 않는다`() {
        val f = endedMeeting()

        commitBehind(
            transactionManager,
            held = {
                notes.findByIdForUpdate(f.noteId)
                runs.saveIfAbsent(
                    TranscriptAnalysisRun.start(TSID.Factory.getTsid().toString(), f.noteId, 1, 1, emptyList()),
                )
            },
            blocked = { assertThat(handler.request(f.noteId)).isNull() },
            // 요청이 밖의 준비 검사를 지나 노트 잠금 대기에 들어간 것을 DB 로 확인한 뒤 커밋한다. 잠금 전에 잠그는 것은 없다
            beforeCommit = { awaitLockWaiters(jdbc, backendPid(jdbc)) },
        )

        assertThat(requests.findLatestByNoteId(f.noteId)).isNull()
        assertThat(outboxEvents.findAll()).isEmpty()
    }

    /**
     * 입력 준비가 상한을 넘겨 분석 실패로 보이는 것과 실제 분석 실패를 화면이 가르게, 흐름 조회의 retryable 이 수동 재요청과 같은 답을 낸다.
     */
    @Test
    fun `입력 준비가 상한을 넘겨 분석 실패로 보여도 다시 요청할 수 없다고 말하고 준비되면 받는다`() {
        val f = endedMeeting(endedAt = Instant.now().minus(analysisProperties.requestTimeout).minusSeconds(60))
        val session = requireNotNull(fixtures.session(f.noteId).id)
        segments.save(TranscriptSegment.create(session, f.noteId, 1, "발화", 0, 1_000))

        val overdue = getFlow(f.userId, f.noteId)
        assertThat(overdue.flow.status).isEqualTo(MeetingAnalysisFlowStatus.ANALYSIS_FAILED)
        assertThat(overdue.retryable).isFalse()
        assertThatThrownBy { handler.requestNowRetryable(f.userId, f.noteId) }
            .isInstanceOfSatisfying(MeetingAnalysisRequestConflictException::class.java) {
                assertThat(it.reasons).containsExactly(MeetingAnalysisConflictReason.INPUT_NOT_READY)
            }

        apply(
            ApplyTranscriptAnalysisRunCommand(
                f.noteId,
                TSID.Factory.getTsid().toString(),
                1,
                1,
                emptyList(),
                emptyList(),
            ),
        )
        val ready = getFlow(f.userId, f.noteId)
        assertThat(ready.flow.status).isEqualTo(MeetingAnalysisFlowStatus.NOT_REQUESTED)
        assertThat(ready.retryable).isTrue()
        val requestId = handler.requestNowRetryable(f.userId, f.noteId)
        assertThat(requests.findById(requestId)?.requestedRegions).contains(MeetingAnalysisRegion.SUMMARY)

        // 요청 뒤 분석 중이면 다시 요청할 수 없다
        val analyzing = getFlow(f.userId, f.noteId)
        assertThat(analyzing.flow.status).isEqualTo(MeetingAnalysisFlowStatus.ANALYZING)
        assertThat(analyzing.retryable).isFalse()
    }

    private fun rejectAbandonedAt(now: Instant): Int = RejectAbandonedTranscriptAnalysisRunsService(
        runs,
        rejectRun,
        analysisProperties,
        Clock.fixed(now, ZoneOffset.UTC),
    )()

    @Test
    fun `실시간 분석이 항목 일부를 버린 구간도 반영된 것으로 보고 요청한다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.PARTIAL_RECORDED)
        assertThat(handler.request(noteId)).isNotNull()
    }

    @Test
    fun `실시간 분석이 항목을 모두 버린 구간도 반영된 것으로 보고 요청한다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.REJECTED_OUTPUT)
        assertThat(handler.request(noteId)).isNotNull()
    }

    // APP-1482: 제공자가 막은 구간을 ai 가 변경 없이 UNPROCESSABLE 로 닫으면 그 구간이 덮여 분석이 시작된다
    @Test
    fun `ai 가 처리하지 못해 변경 없이 닫은 구간도 반영된 것으로 보고 요청한다`() {
        val noteId =
            coveredWith(TranscriptAnalysisRunStatus.REJECTED_OUTPUT, TranscriptAnalysisDropReason.UNPROCESSABLE)

        assertThat(checkInput.pending(noteId)).isNull()
        assertThat(handler.request(noteId)).isNotNull()
    }

    @Test
    fun `거절된 구간을 뒤의 처리 불가 닫기가 덮으면 준비된다`() {
        val f = endedMeeting()
        val segment = segmentAt(f.noteId, 1)
        runCatching { applyAt(f.noteId, listOf(invalidDelta(segment)), emptyList()) }
        assertThat(checkInput.pending(f.noteId)?.reason).isEqualTo("REJECTED_UNRECOVERED")

        applyAt(f.noteId, emptyList(), listOf(TranscriptAnalysisDropReason.UNPROCESSABLE))

        assertThat(sources.findByNoteId(f.noteId).runs.map { it.status })
            .containsExactly(TranscriptAnalysisRunStatus.REJECTED_INVALID, TranscriptAnalysisRunStatus.REJECTED_OUTPUT)
        assertThat(checkInput.pending(f.noteId)).isNull()
    }

    @Test
    fun `처리 불가로 닫은 구간에 늦게 정상 반영이 와도 준비된 채다`() {
        val f = endedMeeting()
        segmentAt(f.noteId, 1)
        applyAt(f.noteId, emptyList(), listOf(TranscriptAnalysisDropReason.UNPROCESSABLE))
        assertThat(checkInput.pending(f.noteId)).isNull()

        applyAt(f.noteId, emptyList(), emptyList())

        assertThat(sources.findByNoteId(f.noteId).runs.map { it.status })
            .containsExactly(TranscriptAnalysisRunStatus.REJECTED_OUTPUT, TranscriptAnalysisRunStatus.APPLIED)
        assertThat(checkInput.pending(f.noteId)).isNull()
        assertThat(handler.request(f.noteId)).isNotNull()
    }

    private fun segmentAt(noteId: String, sequence: Long): TranscriptSegment {
        val session = requireNotNull(fixtures.session(noteId).id)
        return segments.save(TranscriptSegment.create(session, noteId, sequence, "발화", 0, 1_000))
    }

    private fun applyAt(noteId: String, deltas: List<ProposalDelta>, drops: List<TranscriptAnalysisDropReason>) =
        apply(ApplyTranscriptAnalysisRunCommand(noteId, TSID.Factory.getTsid().toString(), 1, 1, deltas, drops))

    /** 내용이 빈 새 명제라 apply 전체가 거절된다(REJECTED_INVALID). */
    private fun invalidDelta(segment: TranscriptSegment) = ProposalDelta(
        CreateOperation,
        null,
        ProposalKind.DECISION,
        "",
        emptyList(),
        listOf(Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")),
        "{}",
        "{}",
    )

    @Test
    fun `apply 가 거절된 구간이 있으면 요청하지 않는다`() {
        val noteId = coveredWith(TranscriptAnalysisRunStatus.REJECTED_INVALID)

        assertThat(handler.request(noteId)).isNull()
    }

    /** 화자 분리가 끝난 회의의 발화 1..3 을 실행 셋이 빈틈없이 덮고, 가운데 실행만 [middle] 상태다. 버림이 있으면 사유는 [drop] 이다. */
    private fun coveredWith(
        middle: TranscriptAnalysisRunStatus,
        drop: TranscriptAnalysisDropReason = TranscriptAnalysisDropReason.SCHEMA_INVALID,
    ): String {
        val f = endedMeeting()
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val session = requireNotNull(fixtures.session(f.noteId).id)
        for (sequence in 1L..3L) {
            val segment = segments.save(TranscriptSegment.create(session, f.noteId, sequence, "발화", 0, 1_000))
            val status = if (sequence == 2L) middle else TranscriptAnalysisRunStatus.APPLIED
            val content = if (status == TranscriptAnalysisRunStatus.REJECTED_INVALID) "" else "내용"
            val citation = Citation(requireNotNull(segment.id), CitationRole.SUPPORTS, "{}")
            val delta = ProposalDelta(
                CreateOperation,
                null,
                ProposalKind.DECISION,
                content,
                emptyList(),
                listOf(citation),
                "{}",
                "{}",
            )
            val deltas = if (status == TranscriptAnalysisRunStatus.REJECTED_OUTPUT) emptyList() else listOf(delta)
            val drops = when (status) {
                TranscriptAnalysisRunStatus.PARTIAL_RECORDED, TranscriptAnalysisRunStatus.REJECTED_OUTPUT -> listOf(
                    drop,
                )

                else -> emptyList()
            }
            val runId = TSID.Factory.getTsid().toString()
            runCatching { apply(ApplyTranscriptAnalysisRunCommand(f.noteId, runId, sequence, sequence, deltas, drops)) }
        }
        assertThat(sources.findByNoteId(f.noteId).runs.map { it.status })
            .containsExactly(TranscriptAnalysisRunStatus.APPLIED, middle, TranscriptAnalysisRunStatus.APPLIED)
        return f.noteId
    }

    @Test
    fun `요청 A 의 프로젝트 대비만 실패하면 RELATIONS 만 상한까지 다시 요청하고 흐름은 검토 가능을 지킨다`() {
        val f = endedMeeting()
        summaryFirstWithFailedRelations(f, "MODEL")

        val first = requireNotNull(handler.retryRelations(f.noteId))

        assertThat(requests.findById(first)?.requestedRegions).containsExactly(MeetingAnalysisRegion.RELATIONS)
        val flow = flows.flow(f.noteId)
        assertThat(flow.status).isEqualTo(MeetingAnalysisFlowStatus.REVIEWABLE)
        assertThat(flow.regions.single { it.region == MeetingAnalysisRegion.RELATIONS }.state)
            .isEqualTo(MeetingAnalysisRegionState.PENDING)
        assertThat(flows.relationsPending(f.noteId)).isTrue()
        // 재요청이 아직 답하지 않았으면 다시 요청할 실패가 없습니다
        assertThat(handler.retryRelations(f.noteId)).isNull()

        settle(first, """{"region":"RELATIONS","status":"FAILED","error":{"code":"MODEL","message":"x"}}""")
        assertThat(flows.relationsPending(f.noteId)).isFalse()
        val second = requireNotNull(handler.retryRelations(f.noteId))
        settle(second, """{"region":"RELATIONS","status":"FAILED","error":{"code":"MODEL","message":"x"}}""")

        assertThat(handler.retryRelations(f.noteId)).isNull()
        assertThat(requests.countRelationsRetries(f.noteId)).isEqualTo(2)
        assertThat(flows.flow(f.noteId).status).isEqualTo(MeetingAnalysisFlowStatus.REVIEWABLE)
    }

    @ParameterizedTest
    @ValueSource(strings = ["INPUT_TOO_LARGE", "MODERATION_BLOCKED"])
    fun `입력이 크거나 제공사가 차단한 프로젝트 대비는 다시 요청하지 않는다`(errorCode: String) {
        val f = endedMeeting()
        summaryFirstWithFailedRelations(f, errorCode)

        assertThat(handler.retryRelations(f.noteId)).isNull()
        assertThat(requests.countRelationsRetries(f.noteId)).isZero()
    }

    @Test
    fun `담당만 재시도하면 성공한 옛 요청 A 의 관계를 계속 조회한다`() {
        val f = endedMeeting()
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val primary = fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v",""" +
                """"result":{"headline":null,"decisions":[],"sections":[]}}""",
            """{"region":"RELATIONS","status":"SUCCEEDED","resultVersion":"v",""" +
                """"result":{"projectRelations":[],"taskChanges":[]}}""",
        )
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.ITEM_ENRICHMENT),
            """{"region":"ITEM_ENRICHMENT","status":"FAILED","error":{"code":"MODEL","message":"x"}}""",
        )
        val before = requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.RELATIONS)

        val retryId = handler.requestNowRetryable(f.userId, f.noteId)

        assertThat(requests.findById(retryId)?.requestedRegions).containsExactly(MeetingAnalysisRegion.ITEM_ENRICHMENT)
        settle(
            retryId,
            """{"region":"ITEM_ENRICHMENT","status":"FAILED","error":{"code":"MODEL","message":"x"}}""",
        )
        val after = requests.findLatestByNoteIdRequesting(f.noteId, MeetingAnalysisRegion.RELATIONS)
        assertThat(after?.id).isEqualTo(primary.id)
        assertThat(after?.callbackBody).isEqualTo(before?.callbackBody)
        assertThat(flows.flow(f.noteId).regions.single { it.region == MeetingAnalysisRegion.RELATIONS }.state)
            .isEqualTo(MeetingAnalysisRegionState.SUCCEEDED)
    }

    /** 요약은 성공하고 프로젝트 대비만 [code] 로 실패해 종결된 판 2 요청 A. */
    private fun summaryFirstWithFailedRelations(f: MemberWithNote, code: String) {
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val requestId = TSID.Factory.getTsid().toString()
        val body = """{"schemaVersion":2,"requestId":"$requestId","requestedRegions":["SUMMARY","RELATIONS"],""" +
            """"inputs":{"noteId":"${f.noteId}","projectId":"${f.projectId}","proposals":[],"utterances":[]}}"""
        requests.save(
            MeetingAnalysisRequest.create(
                requestId,
                f.noteId,
                f.userId,
                body,
                listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            ),
        )
        settle(
            requestId,
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v",""" +
                """"result":{"headline":null,"decisions":[],"sections":[]}}""",
            """{"region":"RELATIONS","status":"FAILED","error":{"code":"$code","message":"x"}}""",
        )
    }

    private fun settle(requestId: String, vararg regions: String) {
        val request = requireNotNull(requests.findById(requestId))
        val runId = TSID.Factory.getTsid().toString()
        request.bindExecution(runId, "v")
        request.storeCallback(
            """{"schemaVersion":2,"runId":"$runId","inputVersion":"v","status":"TERMINAL",""" +
                """"regions":[${regions.joinToString(",")}]}""",
            Instant.now(),
        )
        requests.save(request)
    }

    private fun endedMeeting(endedAt: Instant = Instant.now()): MemberWithNote {
        val f = fixtures.memberWithNote()
        f.note.startMeetingBy(f.userId)
        f.note.endMeeting(endedAt)
        notes.save(f.note)
        return f
    }

    @Test
    fun `회의 시작자가 떠났으면 녹음을 시작한 마지막 세션의 시작자로 요청하고 본문 권한 문맥에도 싣는다`() {
        val f = endedMeeting()
        val earlier = fixtures.addMember(f.workspace, "먼저 녹음한 사람")
        val later = fixtures.addMember(f.workspace, "나중에 녹음한 사람")
        recordedSession(f.noteId, requireNotNull(earlier.id), Instant.now().minusSeconds(120))
        recordedSession(f.noteId, requireNotNull(later.id), Instant.now().minusSeconds(60))
        leave(f, f.userId)

        val requestId = requireNotNull(handler.request(f.noteId))

        val stored = requireNotNull(requests.findById(requestId))
        assertThat(stored.requestedBy).isEqualTo(later.id)
        assertThat(stored.requestBody).contains("\"requestedBy\":\"${later.id}\"")
    }

    @Test
    fun `시작자와 마지막 녹음 시작자가 모두 떠났으면 관리자로 요청한다`() {
        val f = endedMeeting()
        val recorder = fixtures.addMember(f.workspace, "녹음한 사람")
        val admin = fixtures.addMember(f.workspace, "관리자", WorkspaceMemberRole.ADMIN)
        recordedSession(f.noteId, requireNotNull(recorder.id), Instant.now().minusSeconds(60))
        leave(f, f.userId)
        leave(f, requireNotNull(recorder.id))

        val requestId = requireNotNull(handler.request(f.noteId))

        assertThat(requests.findById(requestId)?.requestedBy).isEqualTo(admin.id)
    }

    @Test
    fun `요청자로 풀 수 있는 멤버가 없으면 요청하지 않는다`() {
        val f = endedMeeting()
        leave(f, f.userId)

        assertThat(handler.request(f.noteId)).isNull()
        assertThat(requests.findLatestByNoteId(f.noteId)).isNull()
        assertThat(outboxEvents.findAll()).isEmpty()
    }

    @Test
    fun `시작자가 떠난 노트의 요청 B 도 지금 멤버로 요청한다`() {
        val f = endedMeeting()
        diarizations.save(DiarizationJob.create(f.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        fixtures.meetingAnalysisV2(
            f.note,
            f.userId,
            listOf(MeetingAnalysisRegion.SUMMARY, MeetingAnalysisRegion.RELATIONS),
            """{"region":"SUMMARY","status":"SUCCEEDED","resultVersion":"v",""" +
                """"result":{"headline":null,"decisions":[],"sections":[]}}""",
        )
        val admin = fixtures.addMember(f.workspace, "관리자", WorkspaceMemberRole.ADMIN)
        leave(f, f.userId)

        val requestId = requireNotNull(handler.requestEnrichment(f.noteId))

        val stored = requireNotNull(requests.findById(requestId))
        assertThat(stored.requestedBy).isEqualTo(admin.id)
        assertThat(stored.requestedRegions).contains(MeetingAnalysisRegion.ITEM_ENRICHMENT)
    }

    @Test
    fun `시작자가 떠난 노트의 관계 재시도도 지금 멤버로 요청한다`() {
        val f = endedMeeting()
        summaryFirstWithFailedRelations(f, "MODEL")
        val admin = fixtures.addMember(f.workspace, "관리자", WorkspaceMemberRole.ADMIN)
        leave(f, f.userId)

        val requestId = requireNotNull(handler.retryRelations(f.noteId))

        assertThat(requests.findById(requestId)?.requestedBy).isEqualTo(admin.id)
    }

    @Test
    fun `수동 재요청은 시작자가 떠났어도 부른 멤버를 요청자로 쓴다`() {
        val f = endedMeeting()
        val caller = fixtures.addMember(f.workspace, "다시 요청한 사람")
        val callerId = requireNotNull(caller.id)
        leave(f, f.userId)
        assertThat(handler.request(f.noteId)).isNull()

        val requestId = handler.requestNowRetryable(callerId, f.noteId)

        assertThat(requests.findById(requestId)?.requestedBy).isEqualTo(callerId)
    }

    private fun recordedSession(noteId: String, startedBy: String, startedAt: Instant) {
        val session = TranscriptionSession.create(noteId, startedBy, startedAt.plusSeconds(600))
        session.activate(startedAt, 0, 16_000, 1)
        session.complete(startedAt.plusSeconds(30))
        sessions.saveAndFlush(session)
    }

    private fun leave(f: MemberWithNote, userId: String) {
        members.delete(requireNotNull(members.findByWorkspaceIdAndUserId(f.workspaceId, userId)))
    }
}
