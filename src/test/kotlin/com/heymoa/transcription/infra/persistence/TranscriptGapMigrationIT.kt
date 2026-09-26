package com.heymoa.transcription.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.sql.Connection
import javax.sql.DataSource

/**
 * 노트 삭제는 `notes → transcription_sessions` 를 CASCADE 로 타고 내려온다. 세션을 참조하는 표에 CASCADE 가 없으면
 * 소리가 남은 회의를 못 지운다 — V28 이 `audio_objects` 로 겪은 일이다. 이 표도 그 사슬에 들어 있는지 본다.
 *
 * 공유 스키마는 이미 최신이라 따로 스키마를 만들어 이 마이그레이션까지 올린다.
 */
class TranscriptGapMigrationIT(private val dataSource: DataSource) : AbstractIntegrationTest() {
    @AfterEach
    fun dropSchema() {
        dataSource.connection.use { it.createStatement().execute("DROP SCHEMA IF EXISTS $SCHEMA CASCADE") }
    }

    @Test
    fun `세션이 지워지면 그 세션의 전사 공백도 함께 지워진다`() {
        Flyway.configure()
            .dataSource(dataSource)
            .schemas(SCHEMA)
            .createSchemas(true)
            .locations("classpath:db/migration")
            .outOfOrder(true)
            .target(TARGET)
            .load()
            .migrate()

        dataSource.connection.use { connection ->
            connection.update("SET search_path TO $SCHEMA")
            // 부모 노트 없이 세션을 넣으려고 이 순간만 FK 트리거를 끈다
            connection.update("SET session_replication_role = replica")
            connection.update(
                """
                INSERT INTO transcription_sessions (id, note_id, status, ready_expires_at, started_at, created_at, updated_at)
                VALUES ('S1', 'N1', 'ACTIVE', now(), now(), now(), now())
                """,
            )
            connection.update("RESET session_replication_role")
            connection.update(
                """
                INSERT INTO transcript_gaps (id, transcription_session_id, epoch, kind, started_at_ms, ended_at_ms,
                    created_at, updated_at)
                VALUES ('G1', 'S1', 1, 'TRIM', 0, 3000, now(), now())
                """,
            )

            connection.update("DELETE FROM transcription_sessions WHERE id = 'S1'")

            val remaining = connection.createStatement().use { statement ->
                statement.executeQuery("SELECT count(*) FROM transcript_gaps").use {
                    it.next()
                    it.getInt(1)
                }
            }
            assertThat(remaining).isZero()
            connection.update("RESET search_path")
        }
    }

    private fun Connection.update(sql: String) {
        createStatement().use { it.execute(sql.trimIndent()) }
    }

    companion object {
        private const val SCHEMA = "transcript_gap_probe"
        private const val TARGET = "20260926.1728"
    }
}
