package com.heymoa.note.domain

import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

class MeetingLifecycleBackfillIT(
    private val jdbcTemplate: JdbcTemplate,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val transcriptionSessionJpaRepository: TranscriptionSessionJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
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
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("워크스페이스"))
        val workspaceId = requireNotNull(workspace.id)
        val project = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "프로젝트"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return SavedNote(requireNotNull(note.id), workspaceId)
    }

    private data class SavedNote(val id: String, val workspaceId: String)
}
