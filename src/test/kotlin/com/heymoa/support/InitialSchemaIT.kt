package com.heymoa.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate

class InitialSchemaIT(private val jdbcTemplate: JdbcTemplate) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스 초대와 가입 티켓 스키마를 생성한다`() {
        val tables = jdbcTemplate.queryForList(
            """
            SELECT table_name
            FROM information_schema.tables
            WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
            """.trimIndent(),
            String::class.java,
        )
        val invitationIndexes = jdbcTemplate.queryForList(
            "SELECT indexname FROM pg_indexes WHERE schemaname = 'public' AND tablename = 'workspace_invitations'",
            String::class.java,
        )

        assertThat(tables).contains("workspace_invitations", "signup_tickets")
        assertThat(invitationIndexes).contains("uk_workspace_invitations_pending_workspace_email")
        assertThat(columnLength("workspace_invitations", "id")).isEqualTo(13)
        assertThat(columnLength("signup_tickets", "id")).isEqualTo(13)
    }

    @Test
    fun `같은 워크스페이스와 이메일의 PENDING 초대는 하나만 허용한다`() {
        insertInvitationFixture()
        insertInvitation(id = "0HZX2K7M9Q4AD", tokenDigest = "b".repeat(64))

        assertThatThrownBy {
            insertInvitation(id = "0HZX2K7M9Q4AE", tokenDigest = "c".repeat(64))
        }.hasMessageContaining("uk_workspace_invitations_pending_workspace_email")
    }

    @Test
    fun `종료된 초대가 있으면 같은 이메일로 새 PENDING 초대를 허용한다`() {
        insertInvitationFixture()
        insertInvitation(
            id = "0HZX2K7M9Q4AD",
            tokenDigest = "b".repeat(64),
            status = "EXPIRED",
            resolvedAt = "2026-01-01T00:00:01Z",
        )

        insertInvitation(id = "0HZX2K7M9Q4AE", tokenDigest = "c".repeat(64))

        val count = jdbcTemplate.queryForObject(
            "SELECT count(*) FROM workspace_invitations",
            Long::class.java,
        )
        assertThat(count).isEqualTo(2)
    }

    @Test
    fun `초대 역할과 토큰 버전 제약을 DB에서도 검증한다`() {
        insertInvitationFixture()

        assertThatThrownBy {
            insertInvitation(id = "0HZX2K7M9Q4AD", tokenDigest = "b".repeat(64), role = "OWNER")
        }.hasMessageContaining("ck_workspace_invitations_role")
        assertThatThrownBy {
            insertInvitation(id = "0HZX2K7M9Q4AE", tokenDigest = "c".repeat(64), tokenVersion = 0)
        }.hasMessageContaining("ck_workspace_invitations_token_version")
    }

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

    private fun insertInvitationFixture() {
        jdbcTemplate.update(
            """
            INSERT INTO workspaces (id, name, description, created_at, updated_at)
            VALUES ('0HZX2K7M9Q4AB', '초대 테스트', NULL, now(), now())
            """.trimIndent(),
        )
        jdbcTemplate.update(
            """
            INSERT INTO users (id, name, email, image, default_workspace_id, created_at, updated_at)
            VALUES ('0HZX2K7M9Q4AC', '초대자', 'inviter@example.com', NULL, '0HZX2K7M9Q4AB', now(), now())
            """.trimIndent(),
        )
    }

    private fun insertInvitation(
        id: String,
        tokenDigest: String,
        role: String = "MEMBER",
        status: String = "PENDING",
        tokenVersion: Int = 1,
        resolvedAt: String? = null,
    ) {
        jdbcTemplate.update(
            """
            INSERT INTO workspace_invitations (
              id, workspace_id, inviter_user_id, invitee_email, role, status,
              token_digest, token_version, expires_at, resolved_at, created_at, updated_at
            ) VALUES (?, '0HZX2K7M9Q4AB', '0HZX2K7M9Q4AC', 'invitee@example.com', ?, ?, ?, ?,
                      '2026-01-08T00:00:00Z', ?::timestamptz, now(), now())
            """.trimIndent(),
            id,
            role,
            status,
            tokenDigest,
            tokenVersion,
            resolvedAt,
        )
    }

    private fun columnLength(tableName: String, columnName: String): Int? = jdbcTemplate.queryForObject(
        """
        SELECT character_maximum_length
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = ?
          AND column_name = ?
        """.trimIndent(),
        Int::class.java,
        tableName,
        columnName,
    )
}
