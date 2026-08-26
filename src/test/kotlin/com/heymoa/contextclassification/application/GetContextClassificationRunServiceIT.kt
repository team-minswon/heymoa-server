package com.heymoa.contextclassification.application

import com.heymoa.contextclassification.domain.ContextClassificationRunStatus
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import io.hypersistence.tsid.TSID
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class GetContextClassificationRunServiceIT(
    private val service: GetContextClassificationRunService,
    private val startRunHandler: StartContextClassificationRunHandler,
    private val fixtures: Fixtures,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `없는 runKey는 RUN_NOT_FOUND로 구분한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)

        assertThatThrownBy { service(noteId, TSID.Factory.getTsid().toString()) }
            .isInstanceOf(ContextRunNotFoundException::class.java)
    }

    @Test
    fun `tx1만 커밋된 run은 IN_PROGRESS를 돌려준다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val runKey = TSID.Factory.getTsid().toString()
        startRunHandler(noteId, runKey, "a".repeat(64))

        val result = service(noteId, runKey)

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.IN_PROGRESS)
        assertThat(result.payloadHash).isEqualTo("a".repeat(64))
        assertThat(result.appliedOperationCount).isZero()
        assertThat(result.appliedSemanticUnitCount).isZero()
        assertThat(result.appliedAt).isNull()
        assertThat(result.candidateIds).isEmpty()
    }

    @Test
    fun `terminal run은 저장된 결과를 결정적으로 복구한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val runKey = TSID.Factory.getTsid().toString()
        startRunHandler(noteId, runKey, "a".repeat(64))
        jdbcTemplate.update(
            """UPDATE context_classification_runs
                  SET status = 'APPLIED', applied_count = 1, applied_semantic_unit_count = 1,
                      applied_at = '2026-08-21T01:02:04.005Z', drop_count = 0,
                      candidate_ids_json = '["0HZX2K7M9Q4AB"]'
                WHERE run_key = ?""",
            runKey,
        )

        val result = service(noteId, runKey)

        assertThat(result.status).isEqualTo(ContextClassificationRunStatus.APPLIED)
        assertThat(result.appliedOperationCount).isEqualTo(1)
        assertThat(result.appliedSemanticUnitCount).isEqualTo(1)
        assertThat(result.appliedAt).isNotNull()
        assertThat(result.candidateIds).containsExactly("0HZX2K7M9Q4AB")
    }

    @Test
    fun `terminal stale 복구 조회는 저장된 오류를 replay한다`() {
        val noteId = requireNotNull(fixtures.noteOnly().id)
        val runKey = TSID.Factory.getTsid().toString()
        startRunHandler(noteId, runKey, "a".repeat(64))
        jdbcTemplate.update(
            """UPDATE context_classification_runs
                  SET status = 'REJECTED_STALE', terminal_http_status = 409,
                      terminal_error_code = 'CONTEXT_SNAPSHOT_STALE',
                      terminal_body = '{"success":false,"data":null,"error":{"code":"CONTEXT_SNAPSHOT_STALE","message":"분석 입력이 최신이 아닙니다.","details":null}}'
                WHERE run_key = ?""",
            runKey,
        )

        assertThatThrownBy { service(noteId, runKey) }
            .isInstanceOf(ContextTerminalReplayException::class.java)
    }
}
