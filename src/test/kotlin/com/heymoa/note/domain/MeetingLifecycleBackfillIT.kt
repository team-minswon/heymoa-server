package com.heymoa.note.domain

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

class MeetingLifecycleBackfillIT(
    private val jdbcTemplate: JdbcTemplate,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `종료된 회의는 백필에서 보존한다`() {
        val note = saveNote()
        setStatus(note.id, "ENDED")

        executeBackfill()

        assertThat(readStatus(note.id)).isEqualTo("ENDED")
    }

    @Test
    fun `열린 전사 세션이 있으면 진행 중으로 복원한다`() {
        val note = saveNote()
        setStatus(note.id, "PAUSED")
        transcriptionSessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(note.id, Instant.parse("2026-07-29T00:01:00Z")),
        )

        executeBackfill()

        assertThat(readStatus(note.id)).isEqualTo("IN_PROGRESS")
    }

    @Test
    fun `시작자와 열린 전사 세션이 없으면 시작 전으로 복원한다`() {
        val note = saveNote()
        setStatus(note.id, "IN_PROGRESS")

        executeBackfill()

        assertThat(readStatus(note.id)).isEqualTo("NOT_STARTED")
    }

    @Test
    fun `시작자는 있지만 열린 전사 세션이 없으면 중지로 복원한다`() {
        val note = saveNote()
        val starter = userJpaRepository.saveAndFlush(
            User("시작자", "starter-${note.id}@example.com", null, note.workspaceId),
        )
        setStarter(note.id, requireNotNull(starter.id))

        executeBackfill()

        assertThat(readStatus(note.id)).isEqualTo("PAUSED")
    }

    private fun executeBackfill() = jdbcTemplate.execute(backfillStatement())

    private fun backfillStatement(): String {
        val sql = requireNotNull(javaClass.getResource("/db/migration/V17__restore_meeting_lifecycle.sql")) {
            "V17 마이그레이션 파일을 찾지 못했습니다."
        }.readText()
        return sql.lineSequence()
            .filterNot { it.trimStart().startsWith("--") }
            .joinToString("\n")
            .split(";")
            .map { it.trim() }
            .single { it.startsWith("UPDATE") }
    }

    private fun readStatus(noteId: String): String = requireNotNull(
        jdbcTemplate.queryForObject("SELECT meeting_status FROM notes WHERE id = ?", String::class.java, noteId),
    )

    private fun setStatus(noteId: String, status: String) {
        jdbcTemplate.update("UPDATE notes SET meeting_status = ? WHERE id = ?", status, noteId)
    }

    private fun setStarter(noteId: String, starterId: String) {
        jdbcTemplate.update(
            "UPDATE notes SET meeting_started_by_user_id = ? WHERE id = ?",
            starterId,
            noteId,
        )
    }

    private fun saveNote(): SavedNote {
        // 백필 대상 행에 시작자를 꽂으려면 같은 워크스페이스의 유저가 필요해 워크스페이스를 따로 잡는다.
        val workspace = fixtures.workspace()
        val note = fixtures.note(fixtures.project(workspace))
        return SavedNote(requireNotNull(note.id), requireNotNull(workspace.id))
    }

    private data class SavedNote(val id: String, val workspaceId: String)
}
