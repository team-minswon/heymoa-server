package com.heymoa.analysis.application

import com.heymoa.diarization.application.DiarizationJobRepository
import com.heymoa.diarization.domain.DiarizationJob
import com.heymoa.diarization.domain.DiarizationOutcome
import com.heymoa.diarization.domain.DiarizationSegmentMapping
import com.heymoa.proposal.application.ApplyTranscriptAnalysisRunService
import com.heymoa.proposal.application.TranscriptAnalysisRunRepository
import com.heymoa.proposal.application.dto.ApplyTranscriptAnalysisRunCommand
import com.heymoa.proposal.application.exception.TranscriptAnalysisApplyInvalidException
import com.heymoa.proposal.domain.TranscriptAnalysisRun
import com.heymoa.proposal.domain.TranscriptAnalysisRunStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.TestTsid
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.application.TranscriptSegmentRepository
import com.heymoa.transcription.application.TranscriptionSessionRepository
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.ninjasquad.springmockk.SpykBean
import io.mockk.clearMocks
import io.mockk.every
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.test.util.AopTestUtils
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ReadMeetingAnalysisSourceHandlerIT(
    private val reader: ReadMeetingAnalysisSourceHandler,
    private val fixtures: Fixtures,
    private val jobs: DiarizationJobRepository,
    private val segments: TranscriptSegmentRepository,
    private val sessions: TranscriptionSessionRepository,
    private val apply: ApplyTranscriptAnalysisRunService,
    private val transactionManager: PlatformTransactionManager,
    private val runs: TranscriptAnalysisRunRepository,
    private val jdbc: org.springframework.jdbc.core.JdbcTemplate,
) : AbstractIntegrationTest() {
    /** 요청 보관과 같은 격리 수준의 트랜잭션에서 원본을 읽습니다. */
    private fun read(userId: String, noteId: String) = requireNotNull(
        TransactionTemplate(transactionManager).apply {
            isolationLevel = TransactionDefinition.ISOLATION_REPEATABLE_READ
        }.execute { reader(userId, noteId) },
    )

    // 전사 읽기와 다음 SELECT 사이에 실제 커밋을 넣어 격리 수준의 회귀를 검증합니다.
    @SpykBean
    private lateinit var transcriptDao: TranscriptQueryDao

    @Test
    fun `현재 raw 라벨이 성공 결과와 다르면 출처를 제공하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val sessionId = requireNotNull(sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now())).id)
        val segment = segments.save(TranscriptSegment.create(sessionId, fixture.noteId, 1, "발화", 0, 1_000))
        val segmentId = requireNotNull(segment.id)
        segment.assignSpeaker("A")
        segments.save(segment)
        jobs.save(
            DiarizationJob.create(fixture.noteId).apply {
                completeMapping(listOf(DiarizationSegmentMapping(segmentId, "A")), Instant.now())
            },
        )

        assertThat(read(fixture.userId, fixture.noteId).contents.diarization?.speakerSourceSegmentIds)
            .containsExactly(segmentId)
        segments.save(TranscriptSegment.create(sessionId, fixture.noteId, 2, "늦은 발화", 1_000, 2_000))
        // 새 발화를 이전 성공 대상에 합치지 않습니다. 전체 집합의 대조는 AI가 합니다.
        assertThat(read(fixture.userId, fixture.noteId).contents.diarization?.speakerSourceSegmentIds)
            .containsExactly(segmentId)
        segment.assignSpeaker("B")
        segments.save(segment)

        val source = read(fixture.userId, fixture.noteId)
        assertThat(source.contents.diarization?.speakerSourceSegmentIds).isNull()
        assertThat(source.contents.utterances.map { it.sequence }).containsExactly(1L, 2L)
    }

    @Test
    fun `실제 빈 대상과 출처 없는 과거 성공을 구분합니다`() {
        val legacy = fixtures.memberWithNote()
        jobs.save(DiarizationJob.create(legacy.noteId).apply { awaitReview(DiarizationOutcome.SUCCEEDED) })
        val empty = fixtures.memberWithNote()
        jobs.save(DiarizationJob.create(empty.noteId).apply { completeMapping(emptyList(), Instant.now()) })

        assertThat(read(legacy.userId, legacy.noteId).contents.diarization?.speakerSourceSegmentIds).isNull()
        assertThat(read(empty.userId, empty.noteId).contents.diarization?.speakerSourceSegmentIds).isEmpty()
        assertThat(read(empty.userId, empty.noteId).contents.applyOrderKnown).isTrue()
    }

    @Test
    fun `다른 workspace의 사용자에게 원본을 반환하지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val outsider = fixtures.memberWithNote()

        assertThatThrownBy { read(outsider.userId, fixture.noteId) }
            .isInstanceOf(com.heymoa.workspace.application.exception.WorkspaceNotFoundException::class.java)
    }

    @Test
    fun `실패 구간과 같은 시각의 실제 종결 순서를 읽고 과거 순서 부재를 보존합니다`() {
        val fixture = fixtures.memberWithNote()
        val sessionId = requireNotNull(sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now())).id)
        segments.save(TranscriptSegment.create(sessionId, fixture.noteId, 1, "발화", 0, 1_000))
        val failedId = "0000000000002"
        val successId = "0000000000001"
        val legacyId = "0000000000003"
        TransactionTemplate(transactionManager).executeWithoutResult {
            runs.saveIfAbsent(TranscriptAnalysisRun.start(legacyId, fixture.noteId, 1, 1, emptyList()))
            requireNotNull(runs.findByIdForUpdate(legacyId)).complete(Instant.now())
        }
        assertThatThrownBy {
            apply(ApplyTranscriptAnalysisRunCommand(fixture.noteId, failedId, 1, 99, emptyList(), emptyList()))
        }.isInstanceOf(TranscriptAnalysisApplyInvalidException::class.java)
        apply(ApplyTranscriptAnalysisRunCommand(fixture.noteId, successId, 1, 1, emptyList(), emptyList()))
        jdbc.update(
            "UPDATE transcript_analysis_runs SET completed_at = ? WHERE note_id = ?",
            java.sql.Timestamp.from(Instant.parse("2026-09-01T00:00:00Z")),
            fixture.noteId,
        )

        val source = read(fixture.userId, fixture.noteId).contents
        val ordered = source.runs.filter { it.completionOrder != null }
        assertThat(ordered.map { it.runId }).containsExactly(failedId, successId)
        assertThat(ordered.map { it.status }).containsExactly(
            TranscriptAnalysisRunStatus.REJECTED_INVALID,
            TranscriptAnalysisRunStatus.APPLIED,
        )
        assertThat(ordered.first().toSequence).isEqualTo(99L)
        assertThat(source.runs.single { it.runId == legacyId }.completionOrder).isNull()
        assertThat(source.applyOrderKnown).isFalse()
    }

    @Test
    fun `아직 종결하지 않은 실행은 종결 순서 출처 부재로 세지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        TransactionTemplate(transactionManager).executeWithoutResult {
            runs.saveIfAbsent(
                TranscriptAnalysisRun.start(TestTsid.of("pending-order"), fixture.noteId, 1, 1, emptyList()),
            )
        }

        val source = read(fixture.userId, fixture.noteId).contents
        assertThat(source.runs.single().status).isEqualTo(TranscriptAnalysisRunStatus.IN_PROGRESS)
        assertThat(source.runs.single().completionOrder).isNull()
        assertThat(source.applyOrderKnown).isTrue()
    }

    @Test
    fun `전사를 읽은 뒤 다른 트랜잭션이 성공해도 옛 원본에 새 반영 사실을 붙이지 않습니다`() {
        val fixture = fixtures.memberWithNote()
        val sessionId = requireNotNull(sessions.save(TranscriptionSession.create(fixture.noteId, Instant.now())).id)
        val segmentId = requireNotNull(
            segments.save(TranscriptSegment.create(sessionId, fixture.noteId, 1, "발화", 0, 1_000)).id,
        )
        jobs.save(DiarizationJob.create(fixture.noteId).apply { recordSubmitted("snapshot", Instant.now()) })
        val pool = Executors.newSingleThreadExecutor()
        every { transcriptDao.findAllByNoteId(fixture.noteId) } answers {
            val read = callOriginal()
            pool.submit {
                TransactionTemplate(transactionManager).executeWithoutResult {
                    val segment = requireNotNull(segments.findByNoteIdAndId(fixture.noteId, segmentId))
                    segment.assignSpeaker("A")
                    requireNotNull(jobs.findByProviderJobIdForUpdate("snapshot"))
                        .completeMapping(listOf(DiarizationSegmentMapping(segmentId, "A")), Instant.now())
                }
                apply(
                    ApplyTranscriptAnalysisRunCommand(
                        fixture.noteId,
                        TestTsid.of("after-source"),
                        1,
                        1,
                        emptyList(),
                        emptyList(),
                    ),
                )
            }.get(10, TimeUnit.SECONDS)
            read
        }
        try {
            val old = read(fixture.userId, fixture.noteId)
            assertThat(old.contents.utterances.single().speakerLabel).isNull()
            assertThat(old.contents.diarization?.outcome).isNull()
            assertThat(old.contents.diarization?.speakerSourceSegmentIds).isNull()
            assertThat(old.contents.runs).isEmpty()
        } finally {
            clearMocks(AopTestUtils.getUltimateTargetObject<TranscriptQueryDao>(transcriptDao), answers = true)
            pool.shutdown()
            check(pool.awaitTermination(10, TimeUnit.SECONDS))
        }
        val fresh = read(fixture.userId, fixture.noteId)
        assertThat(fresh.contents.utterances.single().speakerLabel).isEqualTo("A")
        assertThat(fresh.contents.diarization?.speakerSourceSegmentIds).containsExactly(segmentId)
        assertThat(fresh.contents.runs.single().completionOrder).isEqualTo(1L)
        assertThat(fresh.contents.applyOrderKnown).isTrue()
    }
}
