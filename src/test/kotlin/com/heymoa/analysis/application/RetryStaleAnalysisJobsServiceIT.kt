package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.sql.Timestamp
import java.time.Instant

class RetryStaleAnalysisJobsServiceIT(
    private val retryStaleAnalysisJobs: RetryStaleAnalysisJobsService,
    private val staleAnalysisJobHandler: StaleAnalysisJobHandler,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val transcriptSegmentJpaRepository: TranscriptSegmentJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `정체된 PENDING 잡을 재디스패치하고 RUNNING으로 전이한다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(accepted())

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
    }

    @Test
    fun `타임아웃된 RUNNING 잡을 재디스패치한다`() {
        val job = saveStaleJob(AnalysisJobStatus.RUNNING)
        server.enqueue(accepted())

        retryStaleAnalysisJobs()

        val reloaded = reload(job)
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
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
                markSucceeded("개요", "", "")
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
            TranscriptSegment.create(requireNotNull(session.id), 1, "안건을 공유했습니다", 0, 1200),
        )
    }

    private fun saveNote(): String {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return requireNotNull(note.id)
    }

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

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
