package com.heymoa.agentcontext.application

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.heymoa.project.application.GetAgentTasksService
import com.heymoa.project.presentation.api.dto.ProjectTaskListResponse
import com.heymoa.project.presentation.api.dto.ProjectTaskResponse
import com.heymoa.project.presentation.api.dto.WorkspaceTaskListResponse
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import jakarta.persistence.EntityManagerFactory
import org.assertj.core.api.Assertions.assertThat
import org.hibernate.SessionFactory
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import javax.sql.DataSource

class GetAgentTaskPageServiceIT(
    private val page: GetAgentTaskPageService,
    private val all: GetAgentTasksService,
    private val fixtures: Fixtures,
    private val entityManagerFactory: EntityManagerFactory,
    private val dataSource: DataSource,
) : AbstractIntegrationTest() {
    @Test
    fun `수천 건에서 카드 범위를 먼저 적용하고 반환량을 제한한다`() {
        val f = fixtures.memberWithNote()
        val outside = requireNotNull(fixtures.project(f.workspace).id)
        repeat(3000) { index ->
            fixtures.task(
                if (index < 2000) f.projectId else outside,
                "업무 $index",
                due = LocalDate.of(2026, 1, 1).plusDays((index % 30).toLong()),
            )
        }
        val query = GetAgentTasksService.Query(null, null, null, null, false, false)
        val mapper = jacksonObjectMapper()
        val statistics = entityManagerFactory.unwrap(SessionFactory::class.java).statistics
        val wasEnabled = statistics.isStatisticsEnabled
        statistics.isStatisticsEnabled = true
        try {
            val expected = all(f.userId, f.workspaceId, query).tasks.filter { it.projectId == f.projectId }
            val actual = page(f.userId, f.workspaceId, query, setOf(f.projectId), 12, null)
            assertThat(actual.tasks).containsExactlyElementsOf(expected.take(12))
            assertThat(actual.totalCount).isEqualTo(2000)
            assertThat(actual.hasMore).isTrue()
            val report = linkedMapOf<String, Any>()
            listOf("all", "page").forEach { mode ->
                val elapsed = mutableListOf<Long>()
                var rows = 0L
                var statements = 0L
                var bytes = 0
                repeat(5) {
                    statistics.clear()
                    val started = System.nanoTime()
                    val response = if (mode == "all") {
                        ProjectTaskListResponse(
                            all(f.userId, f.workspaceId, query).tasks.filter { it.projectId == f.projectId }
                                .map(ProjectTaskResponse::from),
                        )
                    } else {
                        WorkspaceTaskListResponse.from(
                            page(f.userId, f.workspaceId, query, setOf(f.projectId), 12, null),
                        )
                    }
                    val encoded = mapper.writeValueAsBytes(response)
                    elapsed += System.nanoTime() - started
                    bytes = encoded.size
                    rows = 0L
                    for (statement: String in statistics.queries) {
                        rows += statistics.getQueryStatistics(statement).executionRowCount
                    }
                    statements = statistics.prepareStatementCount
                }
                report[mode] = mapOf(
                    "sqlCount" to statements,
                    "databaseReturnedRows" to rows,
                    "responseDataBytes" to bytes,
                    "medianMillis" to elapsed.sorted()[2] / 1_000_000.0,
                )
                if (mode == "all") {
                    assertThat(rows).isGreaterThanOrEqualTo(3000)
                } else {
                    assertThat(rows).isLessThan(30)
                }
            }
            val logger = LoggerFactory.getLogger("org.hibernate.SQL") as Logger
            val previousLevel = logger.level
            val capture = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(capture)
            logger.level = Level.DEBUG
            try {
                all(f.userId, f.workspaceId, query).tasks
                page(f.userId, f.workspaceId, query, setOf(f.projectId), 12, null)
            } finally {
                logger.level = previousLevel
                logger.detachAppender(capture)
                capture.stop()
            }
            val plans = capture.list.map { it.formattedMessage }
                .filter { it.contains("from project_tasks ") }.distinct().map { sql ->
                    val scoped = sql.substringAfter(" where ").contains(".project_id")
                    val limited = sql.contains("fetch first")
                    val bindings = buildList<Any> {
                        add(f.workspaceId)
                        if (scoped) add(f.projectId)
                        if (limited) add(13)
                    }
                    assertThat(sql.count { it == '?' }).isEqualTo(bindings.size)
                    val plan = dataSource.connection.use { connection ->
                        connection.prepareStatement("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) $sql").use { statement ->
                            bindings.forEachIndexed { index, value -> statement.setObject(index + 1, value) }
                            statement.executeQuery().use { result ->
                                assertThat(result.next()).isTrue()
                                mapper.readTree(result.getString(1))
                            }
                        }
                    }
                    mapOf("sql" to sql, "bindings" to bindings, "plan" to plan)
                }
            assertThat(plans).hasSize(3)
            report["plans"] = plans
            val directory = Files.createDirectories(Path.of("build/reports/app-1159"))
            Files.writeString(
                directory.resolve("task-query-comparison.json"),
                mapper.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(report),
            )
        } finally {
            statistics.clear()
            statistics.isStatisticsEnabled = wasEnabled
        }
    }
}
