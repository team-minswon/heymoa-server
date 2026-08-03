package com.heymoa.support

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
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
        assertThat(definitions).doesNotContainKey("idx_transcript_segments_session_sequence")
    }

    @Test
    fun `이메일은 대소문자 무시 기준으로 유일하다`() {
        // findByEmailIgnoreCase 단건 조회의 전제 — 케이스만 다른 두 계정이 존재하면 조회가 터진다
        jdbcTemplate.update(
            "INSERT INTO workspaces (id, name, created_at, updated_at) VALUES ('0HZXTESTWSPC1', '팀', now(), now())",
        )
        fun insertUser(id: String, email: String) = jdbcTemplate.update(
            "INSERT INTO users (id, name, email, default_workspace_id, created_at, updated_at) " +
                "VALUES (?, '사용자', ?, '0HZXTESTWSPC1', now(), now())",
            id,
            email,
        )
        insertUser("0HZXTESTMAIL1", "dup@heymoa.com")

        assertThatThrownBy { insertUser("0HZXTESTMAIL2", "Dup@HeyMoa.com") }
            .hasMessageContaining("uk_users_email_lower")
    }
}
