package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedger
import com.heymoa.contextclassification.application.dto.AnalysisCandidateLedgerEntry
import com.heymoa.contextclassification.domain.ContextCandidateKind
import com.heymoa.contextclassification.domain.ContextCandidateStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.mockserver.MockServers
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.jayway.jsonpath.JsonPath
import okhttp3.mockwebserver.MockResponse
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant

class RetryStaleAnalysisJobsServiceIT(
    private val retryStaleAnalysisJobs: RetryStaleAnalysisJobsService,
    private val staleAnalysisJobHandler: StaleAnalysisJobHandler,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val candidateLedgerRepository: AnalysisCandidateLedgerSnapshotRepository,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
) : AbstractIntegrationTest() {
    private val server get() = MockServers.ai

    @Test
    fun `정체된 PENDING 잡을 재디스패치하고 RUNNING으로 전이한다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(accepted())

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
        assertDispatched(job)
    }

    @Test
    fun `타임아웃된 RUNNING 잡을 재디스패치한다`() {
        val job = saveStaleJob(AnalysisJobStatus.RUNNING)
        server.enqueue(accepted())

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
        assertDispatched(job)
    }

    @Test
    fun `같은 analysisId의 뒤 요청 B가 와도 워치독은 최초 ledger A를 재전송한다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        val analysisId = requireNotNull(job.id)
        val first = AnalysisCandidateLedger("a".repeat(64), listOf(candidate("0K9GVJT2C4Q2A", 1)))
        val later = AnalysisCandidateLedger("b".repeat(64), listOf(candidate("0K9GVJT2C4Q2B", 2)))
        candidateLedgerRepository.saveFirstAndGet(analysisId, first)
        assertThat(candidateLedgerRepository.saveFirstAndGet(analysisId, later)).isEqualTo(first)
        server.enqueue(accepted())

        retryStaleAnalysisJobs()

        val recorded = server.takeRequest()
        assertThat(recorded.path).isEqualTo("/internal/v1/analyses")
        val body = JsonPath.parse(recorded.body.readUtf8())
        assertThat(body.read<String>("$.candidateLedger.snapshotKey")).isEqualTo("a".repeat(64))
        assertThat(body.read<String>("$.candidateLedger.candidates[0].candidateId"))
            .isEqualTo("0K9GVJT2C4Q2A")
    }

    @Test
    fun `이미 재시도한 정체 잡은 FAILED로 마감한다`() {
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(note).apply { markWatchdogRetried() })
        backdate(requireNotNull(saved.id))

        retryStaleAnalysisJobs()

        val reloaded = reload(saved)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(reloaded.errorCode).isEqualTo("WATCHDOG_TIMEOUT")
    }

    @Test
    fun `재디스패치 HTTP가 실패해도 즉시 FAILED하지 않고 재시도 표시만 남긴다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(MockResponse().setResponseCode(500))

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
        assertDispatched(job)
    }

    @Test
    fun `heymoa-ai가 400을 주면 재시도하지 않고 그 사유로 즉시 FAILED가 된다`() {
        // 이전에는 400도 삼켜서 다음 sweep에서 WATCHDOG_TIMEOUT으로 끝났다. 유저는 20분을
        // 기다린 끝에 진짜 이유가 아니라 타임아웃을 봤다.
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"code":"INVALID_REQUEST","message":"callback 경로가 계약과 다르다"}"""),
        )

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(reloaded.errorCode).isEqualTo("INVALID_REQUEST")
        assertThat(reloaded.errorMessage).isEqualTo("callback 경로가 계약과 다르다")
        assertDispatched(job)
    }

    @Test
    fun `전사가 한 행도 없으면 heymoa-ai를 부르지 않고 FAILED가 된다`() {
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(note))
        backdate(requireNotNull(saved.id))
        val before = server.requestCount

        retryStaleAnalysisJobs()

        val reloaded = reload(saved)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(reloaded.errorCode).isEqualTo("EMPTY_TRANSCRIPT")
        assertThat(server.requestCount).isEqualTo(before)
    }

    @Test
    fun `종료된 잡은 워치독이 손대지 않는다`() {
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(
            AnalysisJob.create(note).apply {
                markSucceeded()
            },
        )
        backdate(requireNotNull(saved.id))

        retryStaleAnalysisJobs()

        assertThat(reload(saved).status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
    }

    @Test
    fun `타임아웃되지 않은 최근 잡은 대상이 아니다`() {
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(note))

        retryStaleAnalysisJobs()

        val reloaded = reload(saved)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(reloaded.retriedByWatchdog).isFalse()
    }

    @Test
    fun `락 획득 후 신선해진 재시도 잡은 실패시키지 않는다`() {
        // 멀티 replica 경합: 다른 인스턴스가 방금 재디스패치해 updatedAt이 갱신된 경우를 모사.
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(
            AnalysisJob.create(note).apply {
                markRunning()
                markWatchdogRetried()
            },
        )

        // threshold가 잡의 updatedAt보다 과거이면(잡이 신선하면) 재확인에서 걸러진다.
        val result = staleAnalysisJobHandler.prepareRetry(requireNotNull(saved.id), Instant.now().minusSeconds(60))

        assertThat(result).isNull()
        assertThat(reload(saved).status).isEqualTo(AnalysisJobStatus.RUNNING)
    }

    private fun reload(job: AnalysisJob): AnalysisJob =
        analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()

    /**
     * 재디스패치가 **실제로 무엇을 보냈는지**를 본다. 상태 전이만 보면 빈 segments나 잘못된
     * callbackUrl을 보내도 초록이다 — [saveTranscript] 주석의 사고가 정확히 그 모양이었고,
     * 그때 픽스는 요청 단언이 아니라 fixture 우회였다. 여기서 본문을 못박아 다시 못 지나가게 한다.
     */
    private fun assertDispatched(job: AnalysisJob): String {
        val recorded = server.takeRequest()
        assertThat(recorded.method).isEqualTo("POST")
        assertThat(recorded.path).isEqualTo("/internal/v1/analyses")
        val rawBody = recorded.body.readUtf8()
        assertThat(rawBody)
            .contains("\"analysisId\":\"${job.id}\"")
            .contains("\"noteId\":\"${job.noteId}\"")
            .contains("\"callbackUrl\":\"http://localhost:8080/internal/v1/callbacks/analyses/${job.id}\"")
            .contains("\"text\":\"안건을 공유했습니다\"")
            .contains("\"startMs\":0")
            .contains("\"endMs\":1200")
        val body = JsonPath.parse(rawBody)
        assertThat(body.read<String>("$.candidateLedger.snapshotKey")).matches("[0-9a-f]{64}")
        assertThat(body.read<List<Any>>("$.candidateLedger.candidates")).isEmpty()
        return rawBody
    }

    private fun candidate(candidateId: String, revision: Long) = AnalysisCandidateLedgerEntry(
        candidateId = candidateId,
        revision = revision,
        kind = ContextCandidateKind.DECISION,
        status = ContextCandidateStatus.OPEN,
        closeReason = null,
        content = "후보 $candidateId",
        evidenceLinks = emptyList(),
        createdSequence = 1,
        lastEvidenceSequence = 1,
        aiSemanticRevisionCount = 0,
    )

    private fun saveStaleJob(status: AnalysisJobStatus): AnalysisJob {
        val note = saveNote()
        saveTranscript(note)
        val job = AnalysisJob.create(note)
        if (status == AnalysisJobStatus.RUNNING) job.markRunning()
        val saved = analysisJobJpaRepository.saveAndFlush(job)
        backdate(requireNotNull(saved.id))
        return saved
    }

    /**
     * 전사를 한 행 심는다. **이게 없으면 디스패치가 빈 전사로 판정해 즉시 FAILED다** —
     * heymoa-ai 계약이 segments가 비면 400이라 보낼 것이 없기 때문이다(APP-196).
     * 이전에는 이 IT들이 전사 없이 돌면서 확정 400이 될 payload를 정상 경로로 통과시켰다.
     * MockWebServer가 202를 주니 초록이었을 뿐이다.
     */
    private fun saveTranscript(noteId: String) {
        val session = transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(noteId, Instant.now().plusSeconds(600)),
        )
        transcriptSegmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(session.id), session.noteId, 1, "안건을 공유했습니다", 0, 1200),
        )
    }

    private fun saveNote(): String = requireNotNull(fixtures.noteOnly().id)

    private fun backdate(jobId: String) {
        jdbcTemplate.update(
            "update analysis_jobs set updated_at = ? where id = ?",
            Timestamp.from(Instant.now().minusSeconds(3600)),
            jobId,
        )
    }

    private fun accepted(): MockResponse = MockResponse()
        .setResponseCode(202)
        .setHeader("Content-Type", "application/json")
        .setBody("""{"analysisId":"0K9GVJT2C4Q1Z","status":"ACCEPTED"}""")
}
