package com.heymoa.analysis.application

import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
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

class AnalysisWatchdogIT(
    private val analysisWatchdog: AnalysisWatchdog,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `정체된 PENDING 잡을 재디스패치하고 RUNNING으로 전이한다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(accepted())

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
    }

    @Test
    fun `타임아웃된 RUNNING 잡을 재디스패치한다`() {
        val job = saveStaleJob(AnalysisJobStatus.RUNNING)
        server.enqueue(accepted())

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.RUNNING)
        assertThat(reloaded.retriedByWatchdog).isTrue()
    }

    @Test
    fun `이미 재시도한 정체 잡은 FAILED로 마감한다`() {
        val note = saveNote()
        val job = AnalysisJob.create(note).apply { markWatchdogRetried() }
        val saved = analysisJobJpaRepository.saveAndFlush(job)
        backdate(requireNotNull(saved.id))

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(reloaded.errorCode).isEqualTo("WATCHDOG_TIMEOUT")
    }

    @Test
    fun `재디스패치 HTTP가 실패하면 FAILED로 마감한다`() {
        val job = saveStaleJob(AnalysisJobStatus.PENDING)
        server.enqueue(MockResponse().setResponseCode(500))

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(job.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.FAILED)
        assertThat(reloaded.errorCode).isEqualTo("WATCHDOG_DISPATCH_FAILED")
        assertThat(reloaded.retriedByWatchdog).isTrue()
    }

    @Test
    fun `종료된 잡은 워치독이 손대지 않는다`() {
        val note = saveNote()
        val job = AnalysisJob.create(note).apply { markSucceeded("개요", "", "") }
        val saved = analysisJobJpaRepository.saveAndFlush(job)
        backdate(requireNotNull(saved.id))

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.SUCCEEDED)
    }

    @Test
    fun `타임아웃되지 않은 최근 잡은 대상이 아니다`() {
        val note = saveNote()
        val saved = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(note))

        analysisWatchdog.sweep()

        val reloaded = analysisJobJpaRepository.findById(requireNotNull(saved.id)).orElseThrow()
        assertThat(reloaded.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(reloaded.retriedByWatchdog).isFalse()
    }

    private fun saveStaleJob(status: AnalysisJobStatus): AnalysisJob {
        val note = saveNote()
        val job = AnalysisJob.create(note)
        if (status == AnalysisJobStatus.RUNNING) job.markRunning()
        val saved = analysisJobJpaRepository.saveAndFlush(job)
        backdate(requireNotNull(saved.id))
        return saved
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
