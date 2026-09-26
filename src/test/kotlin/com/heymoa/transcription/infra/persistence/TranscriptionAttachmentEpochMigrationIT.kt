package com.heymoa.transcription.infra.persistence

import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import java.sql.Connection
import java.sql.SQLException
import javax.sql.DataSource

/**
 * 옛 server 로 되돌려도 새 제약이 남는다(출시 문서). 그래서 두 가지를 본다 — 마이그레이션이 기존 행을 덮지 않는가,
 * 옛 코드의 쓰기(에포크 없이, 순번 = 세션의 최대 + 1)가 새 유일 제약 (세션, 에포크, 순번) 에서 충돌하지 않는가.
 *
 * 공유 스키마는 이미 최신이라 따로 스키마를 만들어 직전 버전까지 올린 뒤 행을 넣고 이 마이그레이션만 더 적용한다.
 */
class TranscriptionAttachmentEpochMigrationIT(private val dataSource: DataSource) : AbstractIntegrationTest() {
    @AfterEach
    fun dropSchema() {
        dataSource.connection.use { it.createStatement().execute("DROP SCHEMA IF EXISTS $SCHEMA CASCADE") }
    }

    @Test
    fun `기존 행의 값은 그대로 두고 새 열을 기본값으로 채운다`() {
        migrate(BEFORE)
        withProbe { connection ->
            connection.update(
                """
                INSERT INTO transcription_sessions (id, note_id, status, ready_expires_at, started_at, created_at, updated_at)
                VALUES ('S1', 'N1', 'ACTIVE', now(), now(), now(), now())
                """,
            )
            connection.update(oldAudioObject(objectSeq = 0))
            connection.update(oldAudioObject(objectSeq = 1))
        }

        migrate(TARGET)

        withProbe { connection ->
            assertThat(
                connection.rows("SELECT status, owner_epoch, lease_until, owner_client_id FROM transcription_sessions"),
            )
                .containsExactly(listOf("ACTIVE", 0, null, null))
            assertThat(
                connection.rows(
                    "SELECT object_seq, epoch, bytes, first_chunk_seq FROM audio_objects ORDER BY object_seq",
                ),
            )
                .containsExactly(listOf<Any>(0, 0, 3_200L, 0), listOf<Any>(1, 0, 3_200L, 10))
        }
    }

    @Test
    fun `옛 코드의 쓰기는 새 에포크 행 뒤에서도 충돌하지 않는다`() {
        migrate(TARGET)
        withProbe { connection ->
            connection.update(oldAudioObject(objectSeq = 0))
            // 새 코드가 다시 붙어 같은 순번을 에포크 1 로 쓴다
            connection.update(
                """
                INSERT INTO audio_objects (id, transcription_session_id, object_seq, epoch, s3_key, bytes, checksum,
                    first_chunk_seq, last_chunk_seq, capture_start_samples, state, created_at, updated_at)
                VALUES ('A-new', 'S1', 0, 1, 'k-new', 3200, 'c', 0, 9, 0, 'COMMITTED', now(), now())
                """,
            )

            // 롤백한 옛 코드: 에포크를 모르고 순번을 DB 에서 받는다
            connection.update(
                """
                INSERT INTO audio_objects (id, transcription_session_id, object_seq, s3_key, bytes, checksum,
                    first_chunk_seq, last_chunk_seq, capture_start_samples, state, created_at, updated_at)
                SELECT 'A-old-next', 'S1', COALESCE(MAX(object_seq), -1) + 1, 'k-old-next', 3200, 'c', 10, 19, 16000,
                    'COMMITTED', now(), now()
                FROM audio_objects WHERE transcription_session_id = 'S1'
                """,
            )

            assertThat(connection.rows("SELECT object_seq, epoch FROM audio_objects ORDER BY object_seq, epoch"))
                .containsExactly(listOf(0, 0), listOf(0, 1), listOf(1, 0))
            // 제약은 여전히 같은 에포크 안의 중복을 막는다
            assertThatThrownBy { connection.update(oldAudioObject(objectSeq = 1, id = "A-dup")) }
                .isInstanceOf(SQLException::class.java)
                .hasMessageContaining("uk_audio_objects_session_epoch_seq")
        }
    }

    private fun migrate(target: String) {
        Flyway.configure()
            .dataSource(dataSource)
            .schemas(SCHEMA)
            .createSchemas(true)
            .locations("classpath:db/migration")
            .outOfOrder(true)
            .target(target)
            .load()
            .migrate()
    }

    /** 부모 행(노트·세션) 없이 넣으려고 이 연결에서만 FK 트리거를 끈다. */
    private fun withProbe(block: (Connection) -> Unit) {
        dataSource.connection.use { connection ->
            connection.update("SET search_path TO $SCHEMA")
            connection.update("SET session_replication_role = replica")
            try {
                block(connection)
            } finally {
                connection.update("RESET session_replication_role")
                connection.update("RESET search_path")
            }
        }
    }

    private fun oldAudioObject(objectSeq: Int, id: String = "A$objectSeq") =
        """
        INSERT INTO audio_objects (id, transcription_session_id, object_seq, s3_key, bytes, checksum,
            first_chunk_seq, last_chunk_seq, capture_start_samples, state, created_at, updated_at)
        VALUES ('$id', 'S1', $objectSeq, 'k-$id', 3200, 'c', ${objectSeq * 10}, ${objectSeq * 10 + 9},
            ${objectSeq * 16_000}, 'COMMITTED', now(), now())
        """

    private fun Connection.update(sql: String) {
        createStatement().use { it.execute(sql.trimIndent()) }
    }

    private fun Connection.rows(sql: String): List<List<Any?>> = createStatement().use { statement ->
        statement.executeQuery(sql).use { result ->
            buildList {
                while (result.next()) add((1..result.metaData.columnCount).map { result.getObject(it) })
            }
        }
    }

    companion object {
        private const val SCHEMA = "migration_probe"
        private const val BEFORE = "20260923.0104"
        private const val TARGET = "20260925.1611"
    }
}
