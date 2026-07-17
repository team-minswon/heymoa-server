package com.heymoa.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class InitialSchemaIT(private val jdbcTemplate: JdbcTemplate) : AbstractIntegrationTest() {
    @Test
    fun `초기 스키마는 사용 중인 테이블만 생성한다`() {
        val tables = jdbcTemplate.queryForList(
            """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
            """.trimIndent(),
            String::class.java,
        )

        assertThat(tables).contains(
            "workspaces",
            "projects",
            "users",
            "workspace_members",
            "accounts",
            "sessions",
            "notes",
            "transcription_sessions",
            "transcript_segments",
        )
        assertThat(tables).doesNotContain("folders", "folder_notes")
    }

    @Test
    fun `초기 인덱스는 실제 조회 정렬과 중복 없이 일치한다`() {
        val definitions = jdbcTemplate.queryForList(
            "SELECT indexname, indexdef FROM pg_indexes WHERE schemaname = 'public'",
        ).associate { it.getValue("indexname") as String to it.getValue("indexdef") as String }

        assertThat(definitions.getValue("idx_projects_workspace_created"))
            .contains("workspace_id", "created_at DESC", "id DESC")
        assertThat(definitions.getValue("idx_transcription_sessions_note_started"))
            .contains("note_id", "started_at NULLS FIRST", "id")
        assertThat(definitions).containsKeys(
            "idx_notes_project_created",
            "uk_transcription_sessions_note_open",
            "uk_transcript_segments_session_sequence",
        )
        assertThat(definitions.getValue("uk_workspace_members_workspace_owner"))
            .contains("workspace_id", "WHERE", "role", "OWNER")
        assertThat(definitions).doesNotContainKey("idx_transcript_segments_session_sequence")

        val defaultWorkspaceNullable = jdbcTemplate.queryForObject(
            """
            SELECT is_nullable
            FROM information_schema.columns
            WHERE table_schema = 'public'
              AND table_name = 'users'
              AND column_name = 'default_workspace_id'
            """.trimIndent(),
            String::class.java,
        )
        assertThat(defaultWorkspaceNullable).isEqualTo("YES")
    }

    @Test
    fun `기존 워크스페이스의 대표 멤버를 OWNER로 승격한다`() {
        val schema = "workspace_owner_backfill_test"
        recreateSchema(schema)
        try {
            flyway(schema, "2").migrate()
            jdbcTemplate.execute(
                """
                INSERT INTO "$schema".workspaces (id, name, description, created_at, updated_at) VALUES
                  ('0HZX2K7M9Q4AB', '관리자 워크스페이스', NULL, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
                  ('0HZX2K7M9Q4AC', '멤버 워크스페이스', NULL, '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');
                INSERT INTO "$schema".users (id, name, email, image, default_workspace_id, created_at, updated_at) VALUES
                  ('0HZX2K7M9Q4AD', '첫 관리자', 'first-admin@example.com', NULL, '0HZX2K7M9Q4AB', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
                  ('0HZX2K7M9Q4AE', '둘째 관리자', 'second-admin@example.com', NULL, '0HZX2K7M9Q4AB', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
                  ('0HZX2K7M9Q4AF', '일반 멤버', 'member@example.com', NULL, '0HZX2K7M9Q4AC', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');
                INSERT INTO "$schema".workspace_members (id, workspace_id, user_id, role, created_at, updated_at) VALUES
                  ('0HZX2K7M9Q4AG', '0HZX2K7M9Q4AB', '0HZX2K7M9Q4AD', 'ADMIN', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
                  ('0HZX2K7M9Q4AH', '0HZX2K7M9Q4AB', '0HZX2K7M9Q4AE', 'ADMIN', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z'),
                  ('0HZX2K7M9Q4AJ', '0HZX2K7M9Q4AC', '0HZX2K7M9Q4AF', 'MEMBER', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z');
                """.trimIndent(),
            )

            flyway(schema).migrate()

            val roles = jdbcTemplate.queryForList(
                "SELECT id, role FROM \"$schema\".workspace_members",
            ).associate { it.getValue("id") as String to it.getValue("role") as String }
            assertThat(roles).containsEntry("0HZX2K7M9Q4AG", "OWNER")
            assertThat(roles).containsEntry("0HZX2K7M9Q4AH", "ADMIN")
            assertThat(roles).containsEntry("0HZX2K7M9Q4AJ", "OWNER")

            assertThatThrownBy {
                jdbcTemplate.update(
                    "UPDATE \"$schema\".workspace_members SET role = 'OWNER' WHERE id = '0HZX2K7M9Q4AH'",
                )
            }.hasMessageContaining("uk_workspace_members_workspace_owner")
        } finally {
            dropSchema(schema)
        }
    }

    @Test
    fun `멤버가 없는 워크스페이스가 있으면 OWNER 마이그레이션을 중단한다`() {
        val schema = "workspace_owner_orphan_test"
        recreateSchema(schema)
        try {
            flyway(schema, "2").migrate()
            jdbcTemplate.update(
                """
                INSERT INTO "$schema".workspaces (id, name, description, created_at, updated_at)
                VALUES ('0HZX2K7M9Q4AB', '고아 워크스페이스', NULL, now(), now())
                """.trimIndent(),
            )

            assertThatThrownBy { flyway(schema).migrate() }
                .rootCause()
                .hasMessageContaining("orphan workspace exists")
        } finally {
            dropSchema(schema)
        }
    }

    private fun flyway(schema: String, target: String? = null): Flyway {
        val configuration = Flyway.configure()
            .dataSource(requireNotNull(jdbcTemplate.dataSource))
            .locations("classpath:db/migration")
            .defaultSchema(schema)
            .schemas(schema)
        if (target != null) {
            configuration.target(target)
        }
        return configuration.load()
    }

    private fun recreateSchema(schema: String) {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE")
        jdbcTemplate.execute("CREATE SCHEMA \"$schema\"")
    }

    private fun dropSchema(schema: String) {
        jdbcTemplate.execute("DROP SCHEMA IF EXISTS \"$schema\" CASCADE")
    }
}
